---
name: release-remote
description: Release Sandbox Agent Remote (the companion plugin in sandbox-agent-remote/) on a remote-v<version> tag, following section 5 of docs/development/RELEASE.md. Run only when the maintainer asks for it.
argument-hint: "[version]"
disable-model-invocation: true
---

# Release Sandbox Agent Remote

Release the companion plugin as `remote-v<version>`. `$ARGUMENTS` is the new version without the leading
`remote-v`; when it is empty, propose the next patch version and wait for the maintainer to confirm it.

`docs/development/RELEASE.md` is the procedure: section 5, which refers to sections 1 and 2 for the parts the
two plugins share. Read them before you start and follow them; this skill only fixes the order and the points
where you stop. Where the two disagree, `RELEASE.md` wins: tell the maintainer, and fix this skill in the same
change.

## Asking the maintainer

Every point below where you wait for the maintainer (the version, the draft of the change notes, the merge,
the push) is a question with the `AskUserQuestion` tool, so that it is answered in a form; never end the turn
with a question in plain text instead. The maintainer may see only the form, so each question carries what it
is about:

- **Version:** the proposed version as the first option (Recommended), with the previous release in its
  description, and the Sandbox Agent Connector it requires (step 1).
- **Change notes:** the full draft in the `preview` of the approving option, as it goes into `plugin.xml`.
  Corrections come through "Other"; ask again with the revised draft.
- **Merge:** the commit, the results of the checks and the open checklist items in the question.
- **Push:** the tag message (`git tag -l remote-v<version> --format='%(contents)'`) in the `preview` of the option
  that pushes both `main` and the tag; offer pushing `main` only and not pushing as the other options.

Only an answer in the form counts as the confirmation; a task notification or your own earlier message is not.

## 1. Check the Sandbox Agent Connector it needs — first

The companion is built against Sandbox Agent Connector of the same commit. A user has to be able to install a
released Sandbox Agent Connector it works with, so check this before anything else:

- The latest release of Sandbox Agent Connector is `git describe --tags --match 'v*' --abbrev=0 main`.
- `SandboxAgentRemoteControl.API_VERSION` (`src/main/kotlin/com/tsuty/sandboxagent/remote/`) must be the same at
  that tag and on `main`, and the API in that package must not have changed since:
  `git diff v<latest> main -- src/main/kotlin/com/tsuty/sandboxagent/remote/`. A change there that the
  companion relies on means **Sandbox Agent Connector has to be released first** (`/release`): stop and tell the
  maintainer.
- The oldest Sandbox Agent Connector it works with is the first `v*` tag with the current `API_VERSION` and
  API. It goes into the first line of the change notes: `Requires Sandbox Agent Connector <version> or later.`

## 2. Check the starting point

- The working tree has no changes to tracked files, and `main` has everything that is to be released.
- The previous release is `git describe --tags --match 'remote-v*' --abbrev=0` (none before the first one).
  The new version is above it.
- The commits to cover are `git log --oneline remote-v<previous>..main -- sandbox-agent-remote/` (all of the
  history of `sandbox-agent-remote/` for the first release), plus changes of the remote control API.

## 3. Prepare the version commit

1. Work on a branch: `git checkout -b release/remote-v<version> main`.
2. Draft the `<change-notes>` section of `sandbox-agent-remote/src/main/resources/META-INF/plugin.xml`, written
   as RELEASE.md section 1 asks and starting with the line of step 1. The first release adds the
   `<change-notes>` element after `<description>`. **Show the draft to the maintainer and wait for approval**
   before writing it.
3. Set `remotePluginVersion` in `gradle.properties`. `pluginVersion` and `docs/AcpSupport.md` are not touched.
4. Update the Japanese counterparts of the documents you changed (`*.ja.md`) the same way. They are never
   committed.

## 4. Check

- `./gradlew :sandbox-agent-remote:test` and `./gradlew :sandbox-agent-remote:verifyPlugin`. They take minutes:
  run them in the background with a timeout and a log file, and read the log. The verifier reports Sandbox
  Agent Connector as a missing dependency, since it is not on JetBrains Marketplace; that alone is expected
  (`REMOTE_COMPANION.md` section 9).
- Go through the checklist of RELEASE.md section 5, item by item, and report each one.

## 5. Commit and merge

- Stage the paths one by one. Never stage a `*.ja.md`.
- Commit, then report and **wait for the maintainer** before merging. Merge into `main` as a fast-forward only
  (`git merge --ff-only`), delete the branch, and run `./gradlew test` on `main`.

## 6. Tag and publish

1. Write the tag message, converted from the new `<change-notes>` section, to a file outside the repository.
2. Create the annotated tag: `git tag -a remote-v<version> --cleanup=verbatim -F <file>`, and show
   `git tag -l remote-v<version> --format='%(contents)'` to the maintainer.
3. **Pushing publishes the release. Push only after the maintainer confirms**, `main` first and then the tag:
   `git push origin main` and `git push origin remote-v<version>`.
4. Follow the `Release Sandbox Agent Remote` workflow (`gh run list --workflow release-remote.yml`,
   `gh run watch`), then check that the release has `SandboxAgentRemote-<version>.zip`, the notes of the tag,
   and that it is not the latest release (`gh release view remote-v<version>`, `gh release list`).

If the workflow fails, report the failing step and its log. Do not delete or move a pushed tag without the
maintainer's confirmation.
