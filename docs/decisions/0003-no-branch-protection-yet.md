---
created: 2026-09-22
provenance: unreviewed
description: Main has no branch protection, what the removed rulesets did, and what still guards the Dependabot token.
---

# 0003: No branch protection on main

Amended by an agent on 2026-12-26, after the user had the last two rulesets, [`CODEOWNERS`](https://github.com/AlexanderReaper7/teaterihuskvarna/blob/41e9db3/.github/CODEOWNERS) and four of the five collaborators removed. Earlier versions, with each ruleset's history, are in git.

## Current state, 2026-12-26

Main has no ruleset and no branch protection. The user asked for their removal on 2026-12-26 and gave no reason. The repository is public, which the user confirmed on 2026-09-30 that the customer permitted. The owner is the only admin, and Klas is the only other collaborator, with the write role.

## Agent notes

GitHub no longer enforces [0020](0020-pull-requests-and-merging.md). Anyone with the write role can push to main, force-push it, or merge a pull request whose checks failed. The checks still run on every pull request and only report.

The rulesets removed on 2026-12-26:

- Main Protection required a pull request, an up-to-date branch, a linear history and the checks `test`, `image`, `check` and `closes-an-issue`. It blocked deletion and force-pushes.
- Only owner merges main let only the admin role update main.

A third, Review required except owner, required one approval. The user deleted it on 2026-11-10.

[`dependabot-merge.yml`](../../.github/workflows/dependabot-merge.yml) merges Dependabot's grouped minor and patch updates with a token of the owner's, by the user's decision of 2026-11-24 in [0020](0020-pull-requests-and-merging.md). [`dependabot-merge.sh`](../../scripts/dependabot-merge.sh) read its required checks from Main Protection and refused to merge without them, so it now lists the same four itself. Where the token is stored:

- It is the secret `DEPENDABOT_MERGE_TOKEN` of the environment [dependabot-merge](https://github.com/AlexanderReaper7/teaterihuskvarna/settings/environments), not a repository secret. A repository secret is handed to a workflow on any branch, and a collaborator with the write role can push a branch with a workflow of their own.
- The environment has one deployment branch rule, `main`. GitHub refuses a job that names the environment from any other branch before the job starts, so the secret never reaches it. Only an admin can change an environment, and the owner is the only admin.
- It is a fine-grained token for this repository alone, with read and write on contents and on pull requests and nothing else. [`dependabot-merge.sh`](../../scripts/dependabot-merge.sh) uses it for two calls, the merge and the comment that asks Dependabot to rebase, and reads everything else with the workflow's own read-only token.

The environment no longer keeps the token from a collaborator. Its branch rule relied on only the owner being able to change main, and Klas's account can now push a workflow there.

Secret scanning, secret scanning push protection, vulnerability alerts and Dependabot security updates are enabled. Squash and rebase merging, automatic branch deletion, read-only default workflow tokens and the ban on Actions approving pull requests are enabled, and merge commits are off.

## Verification

On 2026-12-26 an agent deleted both rulesets and read GitHub's API back: no rulesets, no effective rules on main, `protected` false, and two collaborators, the owner as admin and Klas with write.
