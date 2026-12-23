# Phase check

The last step of every phase in [ROADMAP.md](../ROADMAP.md). Paste the text below into Claude Code when the
phase is built. It asks for the phone first, then tests and fixes until the phase does what
`BUILD_PROMPT.md` and `ROADMAP.md` ask for, and only then marks the phase as done.

The text works for any phase without changes. It must stay under 4,000 characters, the limit of `/goal`. `/goal` judges
only from the pasted text and the conversation, so what it must judge is in the text, and the details are below it.

```text
/goal The current phase operates correctly, and ROADMAP.md shows that phase as "done". Read all of docs/phase-check.md first and obey it, also the part below this text. Do the loop until all the END CONDITIONS are true.

DEFINITIONS
- "Current phase": the phase that BUILD_PROMPT.md gives.
- "Requirement": a feature, a rule, or a "done when" condition for the current phase in BUILD_PROMPT.md or ROADMAP.md. The features of previous phases are also requirements.
- "Bug": a result that does not agree with a requirement.
- "Bug list": BUGS.md. Obey the instructions at its top. Fixed bugs are in BUGS_FIXED.md.
- "Check report": docs/phase-N-checks.md. N is the number of the current phase.

BEFORE THE LOOP
1. Use the question tool to tell the user to connect the phone. Wait for the answer before you build or test.
2. Make sure that "adb devices" shows the phone. If it does not, ask the user again.
3. Read BUILD_PROMPT.md, ROADMAP.md, README.md, and the files in docs/. If BUILD_PROMPT.md and ROADMAP.md give different current phases, ask the user.
4. Make sure that all milestones before the phase check are complete. This includes the design check: docs/design-decisions.md says that the check of this phase is complete. If not, obey the STOP RULE.
5. In the check report, write each requirement and the test that shows it. Add the previous bug fixes from BUGS_FIXED.md and the git history.

LOOP
Step 1: Test.
a. Make sure that the clips, the desktop library and the clips on the phone are not old.
b. Build and install the app. Run all the tests in the "Test" section of README.md, also those on the phone.
c. If a requirement has no test, write a test or do a manual check on the phone.
d. Make sure that each previous bug fix removed its bug.
e. Compare each result with its requirement.
Step 2: Record each new bug in the bug list before you change the code. If a bug occurs again, set it to "open".
Step 3: Fix the cause of each open bug, not the symptom. If possible, first write a test that fails because of the bug. Then make sure that it passes.
Step 4: Update the check report and commit. Show the loop number, the commit, the commands, the number of tests passed, failed and skipped, and the open bugs. If you changed code, a bug is open, or a test failed or was skipped, go to Step 1.

RULES
- Do not remove a test, disable a test, or make a test less strict to get a pass.
- Do not change a requirement. Do not add features from a subsequent phase.
- Do not use an emulator result as proof of codec behavior.
- Do not write that a test or a manual check passed if you did not run it, or if the user did not tell you the result.
- Do not push or merge.
- If the documents call a feature an experiment, its failure does not prevent the end of the phase. Record the result.

END CONDITIONS
Show the proof of each condition in the conversation:
1. One full loop is complete with no code changes and no new bugs. Show its commit, and "git status --short" from before it: no uncommitted code.
2. In that loop, the build and all the necessary tests passed, also on a real phone. Show the counts. No test was skipped.
3. Each requirement has a test result that agrees with it. No manual check is open.
4. The bug list has no open bugs.
5. On the phone, all screens and features operate correctly in landscape mode too.
Only when 1 to 5 are true, update the documents and commit them:
6. In ROADMAP.md, the heading of the current phase shows "done" and the date. The text gives the phone model and the known limits.
7. README.md and the check report agree with the test results.

STOP RULE
Stop without the "done" mark if one of these conditions occurs:
- A milestone before the phase check is not complete.
- The user cannot connect a phone or do a manual check, and all other work is complete.
- The same bug stays open after 3 different fixes.
- 20 turns are complete.
Then show the open bugs, the tests that you did not run, and what the user must do.
```

## Test inputs

An old input can hide a new bug. Before the tests of each loop:

- `python testclips/make.py --check` must report 0 problems. If not, run `make.py` without a name filter.
- Run `run.sh library`. It builds only what changed.
- Run `testclips/push.sh`. It copies only clips that changed.
- Install the app and both test apps from the commit that is tested.

## What counts as a pass

Exit code 0 is not enough.

- **Gradle tests:** run them with `--rerun`, and those of `app/` also with `-PrequireHostTests`. They then fail instead of
  being skipped if the engine library or the clips are missing or old. Take the counts from the `.xml` files in
  `build/test-results/testDebugUnitTest/` of `app/` and `engine/`. `skipped` must be 0.
- **`run.sh` tests:** the last line gives the counts. 0 failed and 0 without a result, and no line starts with `WARNING`. "Not
  applicable" is not a skipped test: that clip has nothing which the test could check.
- **Phone tests:** `adb shell am instrument` ends with exit code 0 even if tests fail. The output must end with
  `OK (n tests)`, for both test apps. Compare n with the number of `@Test` functions.

## Manual checks

Claude can use `adb` to operate the phone, take screenshots and read logs. It cannot hear sound or judge whether picture and
sound fit together. Therefore:

- Do what `adb` can show without the user. Keep the proof, such as what the screenshot showed.
- For the rest, use the question tool. Prepare the phone, then give the user the steps and the pass rule from the check
  report, and ask what happened. Ask for all such checks of a loop together.
- Only the user's answer is a result. Without one, write "open" in the check report. An open check prevents the end of the
  phase.
- Each manual check in the report has steps, the clip, and a pass rule that two people would judge the same way.
- In a later loop, do a manual check again if the code that it depends on changed. If not, its result still counts. Write the
  commit of the result beside it.

## Bugs that stay open

- Two failures are the same bug if they have the same cause. If the cause is not known, they are the same bug if the same
  steps give the same wrong result.
- A fix that does not remove the bug is undone before the next one is tried, except for tests that it added. Write in the bug list
  what was tried and why it did not work. This is also what counts the 3 fixes.

## Saving the progress

A check can take more than one run of `/goal`. Paste the same text again to continue. So that the next run knows where the
last one stopped, the check report has, after every loop:

- the date, the commit, the phone with its Android version, and the desktop's FFmpeg version
  (`pkg-config --modversion libavcodec`);
- each command with the number of tests passed, failed and skipped;
- the manual checks with their results, and what is still open.

Commit code before the tests of a loop, so that the commit in the report is what was tested. Commit only files of this check,
by name. If the user has uncommitted edits in one of them, ask first. The results of an earlier commit are not proof for the END
CONDITIONS if code changed after it.
