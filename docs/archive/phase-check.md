# Phase check

**Archived on 27 December 2026. Not in use.** The user decided that phases no longer end with this check. Do not follow this file unless the
user asks for it. The paths in the text to paste are those from before the move.

The last step of every phase in [ROADMAP.md](../../ROADMAP.md), from Phase 4 on. Paste the text below into Claude Code when the
phase is built. It finds what the phase changed, in code and on the screen, and tests that and what it can affect. It does not test
everything again. It fixes what it finds, until every check that is due has passed. Only then does it mark the phase as done.

The text works for any phase without changes. It must stay under 4,000 characters, the limit of `/goal`. `/goal` judges
only from the pasted text and the conversation, so what it must judge is in the text, and the details are below it.

```text
/goal The current phase operates correctly, and ROADMAP.md shows that phase as "done". Test only what the phase changed and what those changes can affect, in code and UI. First read all of docs/phase-check.md, also below this text, and obey it. Do the loop until all the END CONDITIONS are true.

DEFINITIONS
- "Current phase": the phase that BUILD_PROMPT.md gives.
- "Requirement": a feature, a rule, or a "done when" condition for the current phase in BUILD_PROMPT.md or ROADMAP.md, or a feature of a previous phase.
- "Check": a test (also shipping_tests.py), a manual check, or a screen in portrait or landscape.
- "Due": the check has no valid pass, and the user did not leave it out. A pass is valid until a later change can affect the check. "What to test" below gives the rules.
- "Bug": a result that does not agree with a requirement. Each open bug prevents "done".
- "Bug list": BUGS.md. Obey its top. Fixed bugs are in BUGS_FIXED.md.
- "Check report": docs/phase-N-checks.md. N is the current phase.
- Priority: the requirements say what is correct, docs/phase-check.md how to test (also if an older text asks for all tests again), README.md the usual commands. Record each conflict in the check report and ask the user. An open conflict prevents "done".

BEFORE THE LOOP
1. Read BUILD_PROMPT.md, ROADMAP.md, README.md and the check report.
2. Make sure that all milestones before the phase check are complete, also the design check. If not, obey the STOP RULE.
3. In the check report, write the scope: what changed since the last phase that is "done", what each change can affect, and the checks that are due. List the other checks by group as "not affected".
4. Run "git status --short". Ask about user edits that block a commit.

LOOP
Step 1: Test only the checks that are due.
a. Make sure that no test input is old. Build the app.
b. Run the desktop tests that are due.
c. When they pass, run the phone tests and manual checks that are due. If "adb devices" shows no phone, ask the user to connect it.
d. If a requirement of the current phase has no check, add one.
Step 2: Record each new bug in the bug list before you change the code.
Step 3: Fix the cause of each open bug, not the symptom. If possible, first write a test that fails because of the bug.
Step 4: Find which checks the fixes made due. Update the check report and commit. Show the loop number, the commit, the commands, the results and the open bugs. If a check is due or a bug is open, go to Step 1.

RULES
- Do not run a check that is not due.
- Do not remove or disable a test, or make it less strict.
- Do not change a requirement. Do not add features from a subsequent phase.
- An emulator result is not proof of codec behavior.
- Do not write that a check passed if you did not run it, or if the user did not tell you the result.
- Do not push or merge.

END CONDITIONS
Show the proof of each condition in the conversation:
1. The scope covers each changed file of code, tests, clips and build.
2. No check is due. For each check in the scope, the report has the commit of its pass, or the user's decision to leave it out.
3. The last commit builds, and no code is uncommitted.
4. Each requirement of the current phase has a check. No conflict is open.
5. The bug list has no open bugs. Each bug fixed in this phase names the check that proves the fix, and it passed.
Only when 1 to 5 are true, commit the documents:
6. In ROADMAP.md, the heading of the phase shows "done" and the date. The text gives the Android version of the phone, but not its make or model, and the known limits.
7. README.md and the check report agree with the results.

STOP RULE
Stop without the "done" mark if:
- A milestone before the phase check is not complete.
- Only work that needs the phone or the user is left, and the user cannot do it now.
- The same bug stays open after 3 different fixes.
- 20 turns are complete.
Then show the open bugs, each check that is still due, and what the user must do.
```

## What to test

A check is **due** if one of these is true:

- It, its clips or its requirement is new or was changed, and it has not passed since.
- It never passed, or its last result was not a pass. A test that fails now and then has no valid pass.
- Something changed after its last pass that can affect it.

Every other check is not due and is not run. A pass from any time counts: from this phase, the design check or an earlier phase. So a
feature that was tested when it was built is not tested again if nothing after that can affect it.
If the report gives no commit for a pass, take the commit that first wrote the pass into the report: the last one that
`git log -S'TEXT OF THE PASS' -- REPORT` lists.

**1. List the changes.** Start from the commit that the check report of the last phase marked "done" names as tested, the newest if it names several:
`git diff --stat START..HEAD`. Give each changed function, screen, resource, build file, clip and test a row in the scope table, with its
file. One row can hold those of one feature. Comments and documents need no row, but a changed requirement does.

**2. Find what each change can affect.** Look at the diff, not only at the name of the file.

| Changed | Can affect |
|---|---|
| A function or class | its callers, up to the feature or the screen (`codegraph explore` or a search), and the tests of these |
| Something in C++ that the app reaches through JNI | the same, on the desktop and on the phone |
| A composable, a text, an icon or the theme | the screens that show it, in portrait and in landscape |
| Edit data or the project file | undo, save, open and older versions of the project file |
| A setting of one encoder, format or clip | the tests that use it, not those of the others |
| The manifest, permissions, Gradle, R8 or a dependency | the build, `shipping_tests.py` and the features that use it |
| FFmpeg: a patch, a flag or a version | the codecs and formats that it touches |
| Only a test, or a script for tests | that test, or what the script runs |

**3. Write the checks that are due** beside each change: suites, single tests, manual checks and screens. These are always due:

- the build, when code changed;
- the tests of the bugs that were fixed in this phase, once after the fix;
- `shipping_tests.py`, when code of the app or the engine changed, once on the last commit that did so, as R8 can remove code that only the shipping APK misses.

**4. Write what is not due** by group, such as "sound codecs", with the commit of the last pass and one reason, such as "no change in
`Sound.kt` or its callers since". One line for each group is enough.

**If the effect is not clear,** follow the change in the code. If it is still not clear, run the tests nearest to it. If almost all tests
would be due, as with a new version of FFmpeg, show the user the groups with the time that they need, and ask which to run. Write the
answer in the report. What the user leaves out is no longer due. It is a known limit, not a pass.

**After a fix,** do the same with the diff of the fix. Run the checks that failed and those that the fix can affect. There is no last
loop with everything.

**While a phase is built,** write each pass with its commit in the check report. Each one is a check that the phase check need not run.

## If documents disagree

Each document decides one thing: `BUILD_PROMPT.md` and `ROADMAP.md` what is correct, this file how it is tested, and
`README.md` the usual commands. So a stricter rule here wins over a command in `README.md`. An older text that asks for all tests
again, such as a milestone "Full test run on the phone" or a note in a check report, is about how to test: "What to test" replaces it.
It is no conflict, and such a milestone needs no run of its own. If `BUILD_PROMPT.md` and
`ROADMAP.md` contradict each other, also about which phase is the current one, nothing here decides it. Write both passages in
the check report under "Conflicts" and ask the user. Other work can go on, but the phase is not done while a conflict is open.

## Without a phone

A phone is needed for the checks that are due among the tests in `androidTest`, `shipping_tests.py`, the manual checks and the landscape list. If none of these is due, no phone is needed. Without one:

- Do everything else first: the scope, the build, the desktop tests that are due, and fixes with a desktop test.
- If the user cannot connect a phone then, stop. The phase stays "built, phone check open". It is never done with a
  required phone check open, whatever the reason.
- List in the check report, by name, each phone test and each manual check that is still due.

## Uncommitted edits of the user

Run `git status --short` before the loop, and write down which files are already changed. Those edits are the user's.

| The user's edits are in | What to do |
|---|---|
| Any file except documents (`.md`), also `.gitignore` | They change what is tested. Ask before the tests whether to commit them. Until then, tests can run, but the results are marked "with uncommitted edits in ..." and never count for the END CONDITIONS. After the commit, run these checks again |
| A file that this check must change, such as the check report, `BUGS.md`, `README.md` or a source file with a bug | Ask whether they may go into the same commit. Until then, do not commit that file |
| Any other document | Leave them alone. They block nothing |

If a commit has to wait, the check report is still brought up to date on the disk after the loop: the last commit, the files that
are not committed, the results, and what the user has to decide. Do not start fixing another bug in a file that waits.

## Test inputs

An old input can hide a new bug. Before the tests of each loop, do what the tests that are due need:

- `python testclips/make.py --check` must report 0 problems. If not, run `make.py` without a name filter.
- For the tests of `app/`, run `engine/src/hostTest/run.sh library`. It builds only what changed.
- For phone tests, the phone's FFmpeg must be the one that `engine/ffmpeg/build.sh` makes from its present text and patches. The script writes its own
  checksum, those of the patches and those of the libraries into `BUILD_INFO.txt`, and `phone_tests.py` compares them first, also
  without a phone. If one differs, it stops: run `engine/ffmpeg/build.sh`, as [engine/ffmpeg/README.md](../../engine/ffmpeg/README.md) says.
- Before you use the phone, obey "The test phone" in [AGENTS.md](../../AGENTS.md), also to back up and restore the user's data.
- For phone tests, run `testclips/push.sh`. It copies only clips that changed. `phone_tests.py` checks the clips on the desktop as above, and compares the
  hashes of those on the phone with them. It stops if one differs.
- The app and both test apps must come from the commit that is tested. `phone_tests.py` builds and installs them itself, so commit
  the code first, and do the manual checks with the app that it installed.

For every run, the check report has the commit, the output of `git status --short`, the result of the clip check, when the engine library
was built, and which apps were installed. If a clip or the library was made again and is not the same as before, the tests that use the
changed part are due.

## What counts as a pass

Exit code 0 is not enough, and neither is a total. The check report names the tests that ran and their results.
`python testclips/phone_tests.py --list` lists the tests in the code of all four Gradle folders, and `engine/src/hostTest/cpp` has the
others. Use both to find the tests of a change, also those that `README.md` does not name. The script does not know all of Kotlin: its
top says what it can read. At nested, inherited and parameterized tests, and some rarer forms, it stops with a message. Then extend the
script or write the test in the usual form.

- **Gradle tests:** choose them with `--tests`, for example `./gradlew :app:testDebugUnitTest --rerun -PrequireHostTests --tests
  '*LayoutTest'`. Always use `--rerun`, and for `app/` also `-PrequireHostTests`. They then fail instead of being skipped if the engine
  library or the clips are missing or old. Take the counts from the `.xml` files in `build/test-results/testDebugUnitTest/` of `app/` and
  `engine/`. `skipped` must be 0, and each chosen test must be there.
- **`run.sh` tests:** run `run.sh TEST`, or `run.sh TEST FILTER` for the clips, or the parts of `sound_test` and
  `encoder_test`, whose name has FILTER in it. The last line gives the counts. 0 failed and 0 without a result, and no line starts with `WARNING`. A clip that
  gives two results, or one that was not asked for, counts as failed. "Not applicable" is not a skipped test: that clip has
  nothing which the test could check. But it can hide a gap. For each such clip, the check report names the requirement that is not
  checked with it, and the other test that covers it. If none does, add a manual check.
- **Phone tests:** run `python testclips/phone_tests.py --only NAMES`. NAMES are classes or single tests with commas between them, for
  example `ExportTest,PlayTest#veryShortSoundStartsEveryTime`. The run passed only if it ends with `CHOSEN TESTS PASSED`, or `ALL PASSED` without `--only`, and exit code 0.
  `TESTS PASSED, COMMIT NOT PROVEN` (exit code 2) means that code is not committed. It helps while fixing a bug, but is not a valid pass. `adb shell am instrument`
  alone proves little: it ends with exit code 0 even if tests fail. The script first builds the app and both test apps, installs those that
  differ from the ones on the phone, and compares their hashes with the files on the phone. It stops if they differ. It also stops if a file of the code or of
  FFmpeg has another time or content than at the start: it checks this after the build, before each test app and at the end. So do not edit code
  while it runs. Documents can be edited. Then, for each test app with a chosen test:
  - the tests in the code are exactly those that Android's test runner finds without a filter;
  - each chosen test ran once and ended with status 0. Any other status is a failure, also an unmet condition (`assume`);
  - the output has `OK (n tests)` with the expected number.

  If it ends with `NOT PROVEN: n problems`, only the tests that it lists as `VALID PASS` have passed. If the app broke off, none of its tests is listed.

  If this phone can never meet the condition of a test, ask the user whether to use another phone or to leave the test out.

  Copy into the check report: the command, the commit, the full hashes, the phone's Android version and the results. Keep the folder with the
  output, which the script names, until the phase is done. Without `--only`, the script runs every phone test. Do that only if all are
  due, or if the user asks for it.
- **`shipping_tests.py`** has no choice of parts. It must end with `ALL PASSED`.
- **Experiments** are only the tests that `README.md` calls so: `SmartCutTest` and `smart_test`. They are never due and prevent nothing, also
  when they were changed. If you run one, use its command in [smart-cut.md](../smart-cut.md), and record the result in a row of its own.

## Manual checks

Claude can use `adb` to operate the phone, take screenshots and read logs. It cannot hear sound or judge whether picture and
sound fit together. Therefore:

- Do what `adb` can show without the user. Keep the proof, such as what the screenshot showed.
- For the rest, use the question tool. Prepare the phone, then give the user the steps and the pass rule from the check
  report, and ask what happened. Ask for all such checks of a loop together.
- Only the user's answer is a result. Without one, write "open" in the check report. An open check prevents the end of the
  phase.
- Manual checks of earlier phases are due only by the same rule as all others. Go through the earlier check reports and `README.md`, and copy
  those that a change can affect into the current report.
- Each manual check in the report has steps, the clip, and a pass rule that two people would judge the same way.
- Write the commit beside each result.

## The landscape list

The check report has a table with the screens, sheets, dialogs and menus that a change of this phase can affect, what to do there, and
the result with its date and commit. Take rows for older screens from the earlier check reports, and add what the phase has added. Screens
that no change can affect get no row, only a line under "not affected". Each row is done on the phone, held in landscape, and passes if:

1. every control named in the row can be reached, by scrolling if needed, and does what its label says, as in portrait;
2. no text or control is cut off or covered, also not by the keyboard, the camera or the system bars;
3. turning the phone there and back closes nothing and loses no input or setting;
4. what the row itself adds is true.

In portrait, look at the same screens for 1 and 2.

To find the screens, list the composables in the files that changed, then follow each one to the screen that shows it:

```bash
START=1bd4b2f    # for Phase 4. Use the START of "What to test"
git diff --name-only $START HEAD -- app/src/main | grep '\.kt$' | while read -r f; do [ -f "$f" ] && grep -HA2 '^@Composable' "$f"; done | grep 'fun '
```

Not every composable in a changed file changed: the diff decides. Menus, chips, buttons, texts and icons inside a composable are not found
this way. Read the diff for these.

A failure is a bug like any other. After a code change, the rows that it can affect are due again.

## When a bug counts as fixed

- Every bug on the list prevents the end of the phase, whichever phase it belongs to, because the features of earlier phases are
  requirements too. A wish, or a missing feature of a later phase, is not a bug and does not go on the list.
- The write-up has the steps that show the bug, and names a test that fails without the fix. If no test is practical, it
  says why and names a manual check with steps and a pass rule.
- It moves to `BUGS_FIXED.md` when that test or check passes. The test of an older bug is due only if a change can affect it.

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
- the scope table, and the checks that are due, each with its result and the commit of its pass;
- the groups that are not affected, each with the commit of its last pass and the reason;
- experiments, in rows of their own;
- conflicts between documents;
- the manual checks with their results, and what is still open.

Commit code before the tests of a loop, so that the commit in the report is what was tested. Commit only files of this check,
by name, with `git commit --only <files>`, also when the phase is done. This leaves out what the user has staged. Run `git add` on
new files first. If the user has uncommitted edits in one of them, ask first. A result of an earlier commit stays valid until a
later change can affect it.
