---
name: release
description: Release Sandbox Agent Connector (the root plugin) on a v<version> tag, following docs/development/RELEASE.md. Run only when the maintainer asks for it.
argument-hint: "[version]"
disable-model-invocation: true
---

# Release Sandbox Agent Connector

Release the root plugin as `v<version>`. `$ARGUMENTS` is the new version without the leading `v`; when it is
empty, propose the next patch version and wait for the maintainer to confirm it.

`docs/development/RELEASE.md` is the procedure. Read its sections 1 to 3 before you start and follow them; this
skill only fixes the order and the points where you stop. Where the two disagree, `RELEASE.md` wins: tell the
maintainer, and fix this skill in the same change.

Sandbox Agent Remote (`sandbox-agent-remote/`) is not part of this release; it has its own (`/release-remote`).

## Asking the maintainer

Every point below where you wait for the maintainer (the version, the draft of the change notes, the merge,
the push) is a question with the `AskUserQuestion` tool, so that it is answered in a form; never end the turn
with a question in plain text instead. The maintainer may see only the form, so each question carries what it
is about:

- **Version:** the proposed version as the first option (Recommended), with the previous release in its
  description.
- **Change notes:** the full draft in the `preview` of the approving option, as it goes into `plugin.xml`.
  Corrections come through "Other"; ask again with the revised draft.
- **Merge:** the commit, the results of the checks and the open checklist items in the question.
- **Push:** the tag message (`git tag -l v<version> --format='%(contents)'`) in the `preview` of the option
  that pushes both `main` and the tag; offer pushing `main` only and not pushing as the other options.

Only an answer in the form counts as the confirmation; a task notification or your own earlier message is not.

## 1. Check the starting point

- The working tree has no changes to tracked files, and `main` has everything that is to be released.
- The previous release is `git describe --tags --match 'v*' --abbrev=0`. The new version is above it.
- The commits to cover are `git log --oneline v<previous>..main`. Commits that only touch
  `sandbox-agent-remote/`, tests, documentation or tools are not user-facing changes of this plugin.

## 2. Prepare the version commit (RELEASE.md section 1)

1. Work on a branch: `git checkout -b release/v<version> main`.
2. Draft the `<change-notes>` section from the commits, written as RELEASE.md asks. **Show the draft to the
   maintainer and wait for approval** before writing it into `plugin.xml`.
3. Set `pluginVersion` in `gradle.properties`.
4. Bring `docs/AcpSupport.md` up to date (RELEASE.md "Updating the ACP support status", and its own section 9),
   and the ACP release named in `README.md` and the description in `plugin.xml`.
5. Update the Japanese counterparts of the documents you changed (`*.ja.md`) the same way. They are never
   committed.

## 3. Check

- `./gradlew test` and `./gradlew verifyPlugin`. They take minutes: run them in the background with a timeout
  and a log file, and read the log.
- Go through the checklist of RELEASE.md section 3, item by item, and report each one.

## 4. Commit and merge

- Stage the paths one by one. Never stage a `*.ja.md`.
- Commit, then report and **wait for the maintainer** before merging. Merge into `main` as a fast-forward only
  (`git merge --ff-only`), delete the branch, and run `./gradlew test` on `main`.

## 5. Tag and publish (RELEASE.md section 2)

1. Write the tag message, converted from the new `<change-notes>` section, to a file outside the repository.
2. Create the annotated tag: `git tag -a v<version> --cleanup=verbatim -F <file>`, and show
   `git tag -l v<version> --format='%(contents)'` to the maintainer.
3. **Pushing publishes the release. Push only after the maintainer confirms**, `main` first and then the tag:
   `git push origin main` and `git push origin v<version>`.
4. Follow the `Release` workflow (`gh run list --workflow release.yml`, `gh run watch`), then check that the
   release has `SandboxAgentConnector-<version>.zip` and the notes of the tag (`gh release view v<version>`).

If the workflow fails, report the failing step and its log. Do not delete or move a pushed tag without the
maintainer's confirmation (RELEASE.md describes how to replace a tag without a message).
