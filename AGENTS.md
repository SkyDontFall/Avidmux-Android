# Rules for agents in this project

## The test phone

- This repository is public. Never write the make, model or chip of the test phone in files, commit messages, pull requests, issues or release notes. Write "the test phone" and, if necessary, its Android version. Do not paste device logs, or codec names that contain the name of the chip maker. Search the diff and the message for these before each commit, push, pull request or release.
- The app on the test phone can hold the user's own work, and app tests overwrite it. Before app tests or checks by hand, back up the app's data. After the last test, restore it. Never uninstall the user's app or clear its data.
- The backup helper is `dist/UserDataHelper-test.apk`. It is only on the user's computer, not in Git. If you do not have it, ask the user before you run app tests.
- Only one session uses the phone at a time. Tell the user before you use it.

## Builds

- On the user's Windows computer, set `JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:/Users/Public` before you run Gradle. Without it, Gradle fails with "Unable to establish loopback connection".
- Do not run two Gradle builds in one folder: they damage each other's files. If another session builds here, use a different worktree, or a copy of the project without `build`, `.cxx` and `.git`.
- After a failed build, the old APK stays in the output folder. Do not install or test it.
