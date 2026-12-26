#!/bin/sh
# Merges Dependabot's minor and patch pull requests, one per run, and asks
# Dependabot to rebase the next one. Run by
# .github/workflows/dependabot-merge.yml on main. The user's decision and the
# agent's reasons are in docs/decisions/0020-pull-requests-and-merging.md.
#
#   sh scripts/dependabot-merge.sh             merge and request rebases
#   sh scripts/dependabot-merge.sh --dry-run   only say what it would do
#
# GH_TOKEN reads. MERGE_TOKEN is the owner's token, and is used for exactly two
# calls: the merge, and the comment that asks Dependabot to rebase. A dry run
# needs no MERGE_TOKEN.
#
# A pull request is merged only when all of this holds:
#
# - Dependabot opened it, from a branch of this repository.
# - It is a group called <something>-minor-and-patch, or belongs to no group
#   and every update in it is a minor or a patch one, as the metadata in
#   Dependabot's commit says. That metadata has an update-type for a dependency
#   a manifest names. For one only a lockfile names, as most security updates
#   are, it has none, and the two versions the same commit message gives are
#   compared instead. A major update, an update that removes a dependency, and
#   the pmd and temurin updates stay open, to be merged by hand.
# - Every commit on it is Dependabot's own: authored by dependabot[bot],
#   committed by GitHub (web-flow) and signed by GitHub. Anyone with write
#   access can push to a Dependabot branch, and a commit can name any author,
#   but only GitHub makes a commit with that committer and a valid signature.
# - It has no conflict and is up to date with the base branch.
# - Every check named in REQUIRED has passed on its newest commit, and no
#   other check on that commit has failed or is still running.
#
# Main has no ruleset, so nothing but this script holds these merges to the
# checks. A job renamed in a workflow has to be renamed in REQUIRED too: until
# then the script waits for the old name and merges nothing.
#
# One merge leaves every other pull request behind main. Asking Dependabot to
# rebase them all would build each of them again after every merge, so one is
# asked at a time, and none while another is up to date and waiting for its
# checks.
set -eu

DRY_RUN=false
if [ "${1:-}" = "--dry-run" ]; then
    DRY_RUN=true
fi

REPO=${GITHUB_REPOSITORY:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}
OWNER=${REPO%/*}
NAME=${REPO#*/}
GROUP='^dependabot/.+-minor-and-patch-[0-9a-f]+$'
# The dependencies of the pmd and temurin groups. A security update comes
# outside its group, so the name has to be checked as well.
OWNER_ONLY='^net\.sourceforge\.pmd:|(^|/)eclipse-temurin$'
# A request Dependabot has not acted on is asked again after this long.
REBASE_PATIENCE_SECONDS=$((6 * 60 * 60))

say() {
    echo "$*"
    if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
        echo "- $*" >> "$GITHUB_STEP_SUMMARY"
    fi
}

as_owner() {
    if [ -z "${MERGE_TOKEN:-}" ]; then
        echo "::error::MERGE_TOKEN is empty, so nothing can be merged or rebased." >&2
        exit 1
    fi
    GH_TOKEN=$MERGE_TOKEN "$@"
}

BASE=$(gh api "repos/$REPO" --jq .default_branch)
REQUIRED='["check", "closes-an-issue", "image", "test"]'

# The $ names are GraphQL variables, not shell ones.
# shellcheck disable=SC2016
PULLS=$(gh api graphql -F owner="$OWNER" -F name="$NAME" -F base="$BASE" -f query='
    query($owner: String!, $name: String!, $base: String!) {
      repository(owner: $owner, name: $name) {
        pullRequests(states: OPEN, baseRefName: $base, first: 50, orderBy: {field: CREATED_AT, direction: ASC}) {
          nodes {
            number title isDraft isCrossRepository mergeable headRefName headRefOid
            author { login __typename }
            comments(last: 50) { nodes { body createdAt } }
          }
        }
      }
    }' --jq '[.data.repository.pullRequests.nodes[]
        | select(.author.__typename == "Bot" and .author.login == "dependabot")]')

# Prints why a pull request outside a -minor-and-patch group is left to be
# merged by hand, or nothing when every update in it is a minor or a patch one. Reads
# the message of the newest commit, which judge has found to be Dependabot's
# own before it asks. Its end lists the updates:
#
#   updated-dependencies:
#   - dependency-name: tar
#     dependency-version: 7.5.24
#     dependency-type: indirect
#   ...
#
# "Bumps [tar](...) from 7.5.22 to 7.5.24." or "Updates `tar` from ..." above
# it has the version before.
owner_reason() {
    gh api "repos/$REPO/commits/$1" --jq .commit.message | jq -Rsr --arg owner "$OWNER_ONLY" '
        def value($key): map(select(startswith("  \($key): "))) | first // ""
            | ltrimstr("  \($key): ") | gsub("[\"\u0027]"; "");
        def major: ltrimstr("v") | split(".")[0];
        . as $message
        | [scan("(?:Bumps \\[|Updates `)([^\\]`]+)[\\]`](?:\\([^)]*\\))? from ([^ \n]+) to ([^ \n]+)")
            | {name: .[0], from: .[1], to: (.[2] | rtrimstr("."))}] as $steps
        | [($message | split("\nupdated-dependencies:\n")[1] // "" | split("\n...")[0] // ""
            | split("- dependency-name: ")[1:][] | split("\n")
            | {name: (.[0] | gsub("[\"\u0027]"; "")), version: value("dependency-version"),
               type: value("update-type"), group: value("dependency-group")})] as $updates
        | [$updates[]
            | . as $update
            | if .group != "" then "\(.name) is in the group \(.group)"
              elif .name | test($owner) then "\(.name) is merged by hand"
              elif .type | IN("version-update:semver-minor", "version-update:semver-patch") then empty
              elif .type != "" then "\(.name) is \(.type | ltrimstr("version-update:"))"
              elif any($steps[]; .name == $update.name and .to == $update.version
                  and (.from | major) == (.to | major) and (.to | major | test("^[0-9]+$"))) then empty
              else "\(.name) is not shown to be a minor or patch update"
              end]
        | if ($updates | length) == 0 then "its commit names no updates" else unique | join(", ") end'
}

# Prints one word for a pull request, then a reason: skip, wait, behind or ready.
judge() {
    pull=$1
    number=$(echo "$pull" | jq -r .number)
    head=$(echo "$pull" | jq -r .headRefOid)

    if [ "$(echo "$pull" | jq '.isCrossRepository or .isDraft')" = true ]; then
        echo "skip a draft, or from another repository"
        return
    fi

    foreign=$(gh api "repos/$REPO/pulls/$number/commits" --paginate --jq '[.[]
        | select((.author.login == "dependabot[bot]" and .committer.login == "web-flow"
            and .commit.verification.verified == true and .commit.verification.reason == "valid") | not)
        | .sha[0:7]] | join(" ")')
    if [ -n "$foreign" ]; then
        echo "skip holds commits that are not Dependabot's: $foreign"
        return
    fi

    if ! echo "$pull" | jq -r .headRefName | grep -Eq "$GROUP"; then
        reason=$(owner_reason "$head")
        if [ -n "$reason" ]; then
            echo "skip $reason"
            return
        fi
    fi

    # Before the question of conflicts: a rebase is the answer to both, and
    # GitHub works out whether a pull request merges cleanly only when asked,
    # so the first answer is often that it does not know yet.
    if [ "$(gh api "repos/$REPO/compare/$BASE...$head" --jq .behind_by)" -gt 0 ]; then
        echo "behind $BASE"
        return
    fi

    case $(echo "$pull" | jq -r .mergeable) in
        MERGEABLE) ;;
        CONFLICTING)
            echo "skip conflicts with $BASE"
            return ;;
        *)
            echo "wait GitHub has not worked out whether it merges cleanly"
            return ;;
    esac

    runs=$(gh api "repos/$REPO/commits/$head/check-runs?filter=latest&per_page=100" --paginate \
        --jq '.check_runs[] | {name, status, conclusion}' | jq -s .)
    verdict=$(jq -rn --argjson runs "$runs" --argjson required "$REQUIRED" '
        ($required - [$runs[] | select(.conclusion == "success") | .name]) as $missing
        | [$runs[] | select(.status != "completed") | .name] as $running
        | [$runs[] | select(.status == "completed"
            and (.conclusion | IN("success", "skipped", "neutral") | not)) | .name] as $failed
        | if ($failed | length) > 0 then "skip failed checks: \($failed | unique | join(", "))"
          elif ($running | length) > 0 then "wait checks still running: \($running | unique | join(", "))"
          elif ($missing | length) > 0 then "wait required checks not reported yet: \($missing | join(", "))"
          else "ready"
          end')
    echo "$verdict"
}

# Whether a rebase was asked for after the newest commit, and not too long ago.
rebase_pending() {
    pull=$1
    number=$(echo "$pull" | jq -r .number)
    head=$(echo "$pull" | jq -r .headRefOid)
    pushed=$(gh api "repos/$REPO/commits/$head" --jq .commit.committer.date)
    echo "$pull" | jq -e --arg pushed "$pushed" --argjson patience "$REBASE_PATIENCE_SECONDS" '
        [.comments.nodes[] | select(.body | startswith("@dependabot rebase")) | .createdAt | fromdateiso8601]
        | max as $asked
        | $asked != null and $asked > ($pushed | fromdateiso8601) and (now - $asked) < $patience' > /dev/null
}

count=$(echo "$PULLS" | jq length)
say "$count open pull requests from Dependabot, required checks: $(echo "$REQUIRED" | jq -r 'join(", ")')"

ready=""
waiting=false
behind=""
# Every pull request that is Dependabot's own and has no failure, in order.
eligible=""
index=0
while [ "$index" -lt "$count" ]; do
    pull=$(echo "$PULLS" | jq -c ".[$index]")
    index=$((index + 1))
    number=$(echo "$pull" | jq -r .number)
    verdict=$(judge "$pull")
    say "#$number $(echo "$pull" | jq -r .title): $verdict"
    case $verdict in
        ready)
            eligible="$eligible $number"
            [ -n "$ready" ] || ready=$number ;;
        wait*)
            eligible="$eligible $number"
            waiting=true ;;
        behind*)
            eligible="$eligible $number"
            behind="$behind $number" ;;
    esac
done

acted=false
rebase=""
if [ -n "$ready" ]; then
    head=$(echo "$PULLS" | jq -r ".[] | select(.number == $ready) | .headRefOid")
    acted=true
    if [ "$DRY_RUN" = true ]; then
        say "Would squash-merge #$ready at $head."
    else
        as_owner gh api -X PUT "repos/$REPO/pulls/$ready/merge" -f merge_method=squash -f sha="$head" \
            --jq '"Merged: \(.merged), \(.sha)"'
        say "Squash-merged #$ready at $head."
    fi
    # The merge leaves every other one behind, whatever it was a moment ago.
    for number in $eligible; do
        if [ "$number" != "$ready" ]; then
            rebase=$number
            break
        fi
    done
elif [ "$waiting" = false ]; then
    rebase=$(echo "$behind" | awk '{print $1}')
fi

if [ -n "$rebase" ]; then
    pull=$(echo "$PULLS" | jq -c ".[] | select(.number == $rebase)")
    if rebase_pending "$pull"; then
        say "#$rebase has been asked to rebase and has not moved yet."
    else
        acted=true
        if [ "$DRY_RUN" = true ]; then
            say "Would ask Dependabot to rebase #$rebase."
        else
            as_owner gh api -X POST "repos/$REPO/issues/$rebase/comments" -f body="@dependabot rebase" --jq .html_url
            say "Asked Dependabot to rebase #$rebase."
        fi
    fi
fi

if [ -n "${GITHUB_OUTPUT:-}" ]; then
    echo "acted=$acted" >> "$GITHUB_OUTPUT"
fi
if [ "$acted" = false ]; then
    say "Nothing to do."
fi
