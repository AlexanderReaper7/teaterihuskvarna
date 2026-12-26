---
created: 2026-09-27
provenance: user
description: How a change reaches main, who merges it, and how it gets reviewed.
---

# 0020: Every change reaches main through a pull request

Amended by the user on 2026-11-02. A pull request may close several work items. Amended by an agent on 2026-11-10 with the user's decision that day to delete the review requirement. Amended by an agent on 2026-11-24 with the user's two decisions that day about Dependabot's pull requests. Amended by an agent on 2026-12-26, after the user had the rulesets on main removed. Amended by an agent on 2026-12-26, after the user asked that day for automatic updates: Dependabot's updates outside a group merge too when they are minor or patch. Amended by an agent on 2026-12-26, after the user removed the rule that only the owner merges.

The decisions are the user's. The user gave no reasons beyond choosing, so the reasoning under Agent notes is an agent's. The guide for the team is [branches-and-pull-requests.md](../branches-and-pull-requests.md).

## Decision

Unless dated otherwise, decided by the user on 2026-09-27.

- Whoever has write access may merge a pull request once its checks have passed, the owner's agents included. Until 2026-12-26 only Alexander Öberg merged. The user ended that with the words 'remove the "only i merge" rule from teater, and merge.', and the wording of the new rule is an agent's.
- Dependabot's minor and patch updates merge by themselves, decided by the user on 2026-11-24. At first that meant only the grouped ones. Since 2026-12-26, when the user asked for automatic updates, an update that belongs to no group merges the same way, which is how security updates come. A workflow on GitHub Actions merges them with a token of the owner's, which the user chose over an agent's recommendation of a script on the owner's machine. Everything else Dependabot opens is merged by hand: a major update, and the groups `pmd` and `temurin`.
- A pull request is squash merged or rebase merged, chosen per pull request by whoever merges. Merge commits are off. A squash commit takes the pull request's title and description.
- A branch is brought up to date by merging main into it. A pushed branch is never rebased or force-pushed.
- A branch is created from its issue, with the issue's "Create a branch" button or `gh issue develop`, which names it `<issue>-<slug>` and links it to the issue.
- A pull request may close several work items, decided by the user on 2026-11-02. It is opened as a draft early. Its description names its issues with closing keywords, `Closes #N`, and a check fails a pull request that closes no issue. The label `no-issue` exempts a pull request from the check, and stays visible on it.
- The owner's own work, agents included, goes through pull requests too. The owner's agents may rebase their branches.
- CI's [`build.yml`](../../.github/workflows/build.yml) and [`docs.yml`](../../.github/workflows/docs.yml) run on every pull request, and on push only to main.
- Automatic review: a reviewing agent runs on the owner's machine, and its findings stay private to the owner. Before anything is built, a time-boxed spike checks whether a T3 Code thread can host the review, so the owner can follow it as it runs. `t3` 0.0.42 has no command that starts a thread.
- GitHub does not enforce this record. The user requested protection on 2026-09-30 and had it removed on 2026-12-26. [0003](0003-no-branch-protection-yet.md) has the current state.

## Agent notes

- How Dependabot's updates merge by themselves is the agent's design. [`dependabot-merge.yml`](../../.github/workflows/dependabot-merge.yml) runs [`dependabot-merge.sh`](../../scripts/dependabot-merge.sh), whose first comment lists what a pull request must be before it is merged: Dependabot's own, in a group whose name ends in `-minor-and-patch` or outside every group with only minor and patch updates in it, holding only commits GitHub made and signed for Dependabot, up to date with main, and green on the four checks the script lists with no other check failed or running. Main has no ruleset to require them, so the script is the only thing that does.
- For an update outside a group the script reads the metadata at the end of Dependabot's commit message. It has an `update-type` for a dependency that a manifest names. For one that only a lockfile names it has none, measured on 2026-12-26 on #294, #295, #298, #303, #305 and #306, all of them security updates for the Studio. There the script compares the two versions the same message gives, and asks that the new one is the metadata's. An update it cannot show to be minor or patch is left to be merged by hand, and so are `net.sourceforge.pmd` and `eclipse-temurin` by name, because a security update comes outside its group.
- The token is a secret of the environment `dependabot-merge`, which accepts jobs from main only, because a repository secret can be read by a workflow on any branch and every collaborator can push one. [0003](0003-no-branch-protection-yet.md) has the settings, and why they no longer keep the token from a collaborator.
- One pull request merges per run, and then Dependabot is asked to rebase the next with the comment `@dependabot rebase`. The script requires an up-to-date branch, so each merge leaves the others behind. Merging main into Dependabot's branch, as this record asks of people, would add a commit that is not Dependabot's, and the script would then refuse the pull request.
- What merging by itself gives up: nobody reads these changes before they reach main, and the Playwright suite does not run on them, because [`e2e.yml`](../../.github/workflows/e2e.yml) starts by hand only. The `npm-minor-and-patch` group covers [`e2e/`](../../e2e/), so a Playwright update that breaks the suite is found at the next run of `sh e2e/run.sh`, not at the merge. None of the four checks builds [`studio/`](../../studio/) either, so an update that breaks the Studio is found when someone next builds it.
- The customer's rule that every change is reviewed by at least one other student ("Regler för kod" in [projektplan-original.md](../projektplan-original.md)) is not changed by this record, so the guide keeps it: a student reviews, then the pull request is merged. The user has not said whether the automatic review replaces the student's.
- Squash exists for the students: a branch of "wip" and "fix" commits becomes one commit on main, and one `git revert` undoes the pull request. Rebase exists for the owner, whose agents write a series of commits meant to stay separate. Whoever merges picks the method, and the guide tells the students to squash.
- Merging main in, rather than rebasing, is for the students. Force-pushing a rebased branch is how a junior loses work or overwrites a teammate's, and squash throws the merge commits away anyway.
- A squash merged branch is not an ancestor of main, so `git branch -d` refuses to delete it locally. The guide says to use `git branch -D` after the merge, so the refusal does not look like lost work.
- The check reads `closingIssuesReferences` from GitHub's GraphQL API rather than searching the description, so it agrees with what GitHub will actually close. An issue linked by hand under Development counts too, but linking one does not rerun the check.
- The agent recommends triggering the review from the owner's machine rather than with a self-hosted GitHub Actions runner: a `pull_request` run uses the workflow file from the pull request's branch, so anyone with write access could run commands on the owner's machine. The reviewing agent reads untrusted text, so it gets read-only tools and no GitHub token, and the script around it does the rest.
- GitHub does not mark a pull request as missing an approval, so the customer's rule that another student reviews every change is for whoever merges to check. The guide still asks the students for the review.
- CI on push to every branch built each commit on a pull request twice, once for the push and once for the pull request. The last 30 runs of [`build.yml`](../../.github/workflows/build.yml) took 4 to 6 minutes each. A branch without a pull request now gets no CI.
