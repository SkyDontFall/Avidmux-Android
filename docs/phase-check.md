# Phase check

The last step of every phase in [ROADMAP.md](../ROADMAP.md). Paste the text below into Claude Code when the
phase is built. It plans the tests, runs those on the desktop, asks for the phone when they pass, and tests and fixes until
the phase does what `BUILD_PROMPT.md` and `ROADMAP.md` ask for. Only then does it mark the phase as done.

The text works for any phase without changes. It must stay under 4,000 characters, the limit of `/goal`. `/goal` judges
only from the pasted text and the conversation, so what it must judge is in the text, and the details are below it.

```text
/goal The current phase operates correctly, and ROADMAP.md shows that phase as "done". Read all of docs/phase-check.md first and obey it, also the part below this text. Do the loop until all the END CONDITIONS are true.

DEFINITIONS
- "Current phase": the phase that BUILD_PROMPT.md gives.
- "Requirement": a feature, a rule, or a "done when" condition for the current phase in BUILD_PROMPT.md or ROADMAP.md. The features of previous phases are also requirements.
- "Bug": a result that does not agree with a requirement. Each open bug prevents "done", also one from a previous phase.
- "Bug list": BUGS.md. Obey its top. Fixed bugs are in BUGS_FIXED.md.
- "Check report": docs/phase-N-checks.md. N is the current phase.
- Priority: the requirements say what is correct, docs/phase-check.md how to test, README.md the usual commands. Record each conflict in the check report and ask the user. An open conflict prevents "done".

BEFORE THE LOOP
1. Read BUILD_PROMPT.md, ROADMAP.md, README.md and docs/.
2. Make sure that all milestones before the phase check are complete, also the design check (docs/design-decisions.md says so). If not, obey the STOP RULE.
3. In the check report, write the test plan: each requirement, fixed bug, test suite and landscape row with its check. Mark what needs the phone.
4. Run "git status --short". Ask about user edits that block a commit.

LOOP
Step 1: Test.
a. Make sure that no test input is old.
b. Build the app. Run all desktop tests.
c. When they pass, ask the user to connect the phone, if "adb devices" does not show it. Install the app. Run all phone tests and manual checks.
d. If a requirement has no test, write one or add a manual check.
e. Compare each result with its requirement, and the tests that ran with those in the project.
Step 2: Record each new bug in the bug list before you change the code. If a bug occurs again, set it to "open".
Step 3: Fix the cause of each open bug, not the symptom. If possible, first write a test that fails because of the bug.
Step 4: Update the check report and commit. Show the loop number, the commit, the commands, the tests passed, failed and skipped, and the open bugs. If you changed code, a bug is open, or a required test failed or was skipped, go to Step 1.

RULES
- Do not remove or disable a test, or make it less strict.
- Do not change a requirement. Do not add features from a subsequent phase.
- An emulator result is not proof of codec behavior.
- Do not write that a check passed if you did not run it, or if the user did not tell you the result.
- Do not push or merge.
- Skip a test only as "Tests that can be skipped" below allows.

END CONDITIONS
Show the proof of each condition in the conversation:
1. One full loop is complete with no code changes and no new bugs. Show its commit, and "git status --short" from before it: no uncommitted code.
2. In that loop, the build passed and every required test passed, also on a real phone, or was skipped as the RULES allow. No other test was skipped. Show the counts. Report experiments and "Not applicable" results separately.
3. Each requirement has a result that agrees with it. No manual check or conflict is open.
4. The bug list has no open bugs. Each fixed bug names the check that proves the fix, and it passed.
5. Each row of the landscape list passed on the phone.
Only when 1 to 5 are true, update the documents and commit them:
6. In ROADMAP.md, the heading of the phase shows "done" and the date. The text gives the Android version of the phone, but not its make or model, and the known limits.
7. README.md and the check report agree with the results.

STOP RULE
Stop without the "done" mark if:
- A milestone before the phase check is not complete.
- Only work that needs the phone or the user is left, and the user cannot do it now.
- The same bug stays open after 3 different fixes.
- 20 turns are complete.
Then the phase is incomplete. Show the open bugs, each check that did not run, and what the user must do.
```

## If documents disagree

Each document decides one thing: `BUILD_PROMPT.md` and `ROADMAP.md` what is correct, this file how it is tested, and
`README.md` the usual commands. So a stricter rule here wins over a command in `README.md`. If `BUILD_PROMPT.md` and
`ROADMAP.md` contradict each other, also about which phase is the current one, nothing here decides it. Write both passages in
the check report under "Conflicts" and ask the user. Other work can go on, but the phase is not done while a conflict is open.

## Without a phone

A phone is needed for the tests in `androidTest`, the manual checks and the landscape list, and for nothing else. Without one:

- Do everything else first: the plan, the build, the desktop tests, and fixes with a desktop test.
- If the user cannot connect a phone then, stop. The phase stays "built, phone check open". It is never done with a
  required phone check open, whatever the reason.
- List in the check report, by name, each phone suite and each manual check that is open.

## Uncommitted edits of the user

Run `git status --short` before the loop, and write down which files are already changed. Those edits are the user's.

| The user's edits are in | What to do |
|---|---|
| Code, tests, clips scripts or build files | They change what is tested. Ask whether to commit them. Until then, tests can run, but the results are marked "with uncommitted edits in ..." and do not count for the END CONDITIONS |
| A file that this check must change, such as the check report, `BUGS.md`, `README.md` or a source file with a bug | Ask whether they may go into the same commit. Until then, do not commit that file |
| Any other file | Leave them alone. They block nothing |

If a commit has to wait, the check report is still brought up to date on the disk after the loop: the last commit, the files that
are not committed, the results, and what the user has to decide. Do not start fixing another bug in a file that waits.

## Test inputs

An old input can hide a new bug. Before the tests of each loop:

- `python testclips/make.py --check` must report 0 problems. If not, run `make.py` without a name filter.
- Run `run.sh library`. It builds only what changed.
- The phone's FFmpeg must be the one that `engine/ffmpeg/build.sh` makes from its present text and patches. The script writes its own
  checksum, those of the patches and those of the libraries into `BUILD_INFO.txt`, and `phone_tests.py` compares them first, also
  without a phone. It stops if one differs. Then run `engine/ffmpeg/build.sh`, as [engine/ffmpeg/README.md](../engine/ffmpeg/README.md) says.
- Run `testclips/push.sh`. It copies only clips that changed. `phone_tests.py` checks the clips on the desktop as above, and compares the
  hashes of those on the phone with them. It stops if one differs.
- The app and both test apps must come from the commit that is tested. `phone_tests.py` builds and installs them itself, so commit
  the code first, and do the manual checks with the app that it installed.

For every run, the check report has the commit, the output of `git status --short`, the result of the clip check, when the engine library
was built, and which apps were installed. "Only documents changed since" is a claim about these inputs too: show `git diff --stat` from the
commit of the run, and check the clips and the library again. If one of them was made again, the tests that use it run again.

## Tests that can be skipped

To save time, skip a test that passed consistently in earlier runs, if the code related to it did not change since. This is also
true for results from earlier phases, and for manual checks. The earlier result still counts:

- In the check report, write the commit of that result beside the test, and why the changes since then cannot affect it.
- Test code counts too: if the test itself or its clips changed, run it.
- If you are not sure that the change is unrelated, run it. A test that failed now and then did not pass consistently.
- `phone_tests.py` runs everything. To run only some tests, use `adb shell am instrument` with `-e class`, and read from its output
  which tests ran and passed.

## What counts as a pass

Exit code 0 is not enough, and neither is a total. The check report has one row for each suite: every `*_test.cpp`, the
two Gradle commands and the two test apps. Compare these rows with the test files in the project (`app/src/test`, `engine/src/test`,
`engine/src/hostTest/cpp`, `app/src/androidTest` and `engine/src/androidTest`), so that no file is left out, also if `README.md`
does not name it. `python testclips/phone_tests.py --list` lists the tests in the code of all four Gradle folders. It does not
know all of Kotlin: the top of the script says what it can read. At nested, inherited and parameterized tests, and some rarer forms, it
stops with a message. Then extend the script or write the test in the usual form.

- **Gradle tests:** run them with `--rerun`, and those of `app/` also with `-PrequireHostTests`. They then fail instead of
  being skipped if the engine library or the clips are missing or old. Take the counts from the `.xml` files in
  `build/test-results/testDebugUnitTest/` of `app/` and `engine/`. `skipped` must be 0, and `tests` the number that `--list`
  gives for `app/src/test` or `engine/src/test`.
- **`run.sh` tests:** the last line gives the counts. 0 failed and 0 without a result, and no line starts with `WARNING`. A clip that
  gives two results, or one that was not asked for, counts as failed. "Not applicable" is not a skipped test: that clip has
  nothing which the test could check. But it can hide a gap. For each such clip, the check report names the requirement that is not
  checked with it, and the other test that covers it. If none does, add a manual check.
- **Phone tests:** run `python testclips/phone_tests.py`. It must end with `ALL PASSED` and exit code 0. `TESTS PASSED, COMMIT NOT PROVEN`
  (exit code 2) means that code is not committed. It helps while fixing a bug, but never counts for the END CONDITIONS. `adb shell am instrument` alone proves
  little: it ends with exit code 0 even if tests fail, and its `OK (n tests)` does not say which tests ran. The script first
  builds the app and both test apps, installs those that the phone does not have, and compares their hashes with the files on the phone.
  It stops if they differ. It also stops if a file of the code or of FFmpeg has another time or content than at the start: it checks this
  after the build, before each test app and at the end. So do not edit code while it runs. Documents can be edited. Then, for
  each of the two test apps:
  - the tests in the code are exactly those that Android's test runner finds without a filter. The two lists are made independently, so
    a test that only one of them misses is reported. A test that both miss is one that the runner cannot run at all. That is a mistake in
    the test, and neither list can show it;
  - each of them, without the experiment, ran once and ended with status 0. Any other status is a failure, also an unmet condition
    (`assume`). Tests that did not run, did not finish, ran twice or belong to another app are reported one by one;
  - the output has `OK (n tests)` with the expected number.

  Copy all that it prints into the check report: the commit, the full hashes, the phone, the number of tests in each of the three lists, and
  the tests that it left out. It names the folder with the lists in full. Keep that folder until the phase is done.
- **Experiments,** such as `SmartCutTest` and `smart_test`, run in a command of their own, as `README.md` shows. Name each test
  that was filtered out in the check report, in a row of its own. An experiment's result is recorded, but it does not decide anything.

## Manual checks

Claude can use `adb` to operate the phone, take screenshots and read logs. It cannot hear sound or judge whether picture and
sound fit together. Therefore:

- Do what `adb` can show without the user. Keep the proof, such as what the screenshot showed.
- For the rest, use the question tool. Prepare the phone, then give the user the steps and the pass rule from the check
  report, and ask what happened. Ask for all such checks of a loop together.
- Only the user's answer is a result. Without one, write "open" in the check report. An open check prevents the end of the
  phase.
- The manual checks of earlier phases count too, as their features are still requirements. Before the first loop, go through the
  earlier check reports and `README.md`. The current report lists each check done by hand there, with the row that covers it now and
  why. An earlier result still counts only if nothing that it depends on has changed since its commit: name both.
- Each manual check in the report has steps, the clip, and a pass rule that two people would judge the same way.
- In a later loop, do a manual check again if the code that it depends on changed. If not, its result still counts. Write the
  commit of the result beside it.

## The landscape list

"Everything works in landscape" can only be checked against a list. The check report has a table with every screen, sheet, dialog
and menu, what to do there, and the result with its date and commit. Before the first loop, compare it with the composables in
`app/src/main`, and add what the phase has added. Each row is done on the phone, held in landscape, and passes if:

1. every control named in the row can be reached, by scrolling if needed, and does what its label says, as in portrait;
2. no text or control is cut off or covered, also not by the keyboard, the camera or the system bars;
3. turning the phone there and back closes nothing and loses no input or setting;
4. what the row itself adds is true.

The check report also has a table "Which row shows which part of the screen", with every composable in the first column. This compares it
with the code, in both directions. Put the output into the report. It must end with `same names`:

```bash
REPORT=docs/phase-3-checks.md    # the report of the current phase
in_code() { grep -rhA2 '^@Composable' app/src/main --include=*.kt | sed -nE 's/.*fun (<[^>]*> )?([A-Za-z]+\.)?([A-Z][A-Za-z]+)\(.*/\3/p' | sort -u; }
in_table() { sed -n '/^### Which row shows/,/^## /p' $REPORT | grep '^|' | cut -d'|' -f2 | grep -oE '`[A-Z][A-Za-z]+`' | tr -d '`' | sort -u; }
echo "code $(in_code | wc -l), table $(in_table | wc -l)"; diff <(in_code) <(in_table) && echo "same names"
```

Menus, chips and buttons inside a composable are not found this way. Read the code for these.

A failure is a bug like any other. After a code change, the rows that depend on that code are done again.

## When a bug counts as fixed

- Every bug on the list prevents the end of the phase, whichever phase it belongs to, because the features of earlier phases are
  requirements too. A wish, or a missing feature of a later phase, is not a bug and does not go on the list.
- The write-up has the steps that show the bug, and names a test that fails without the fix. If no test is practical, it
  says why and names a manual check with steps and a pass rule.
- It moves to `BUGS_FIXED.md` when that test or check passes. In the last loop, all tests and checks named there must pass
  again. The check report says where those that are done by hand are listed.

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
- one table of the last full loop, with a row for each suite: expected, passed, failed, skipped, and "not applicable";
- experiments and tests that were filtered out, in rows of their own;
- conflicts between documents;
- the manual checks with their results, and what is still open.

Commit code before the tests of a loop, so that the commit in the report is what was tested. Commit only files of this check,
by name, with `git commit --only <files>`, also when the phase is done. This leaves out what the user has staged. Run `git add` on
new files first. If the user has uncommitted edits in one of them, ask first. The results of an earlier commit are not proof for the END
CONDITIONS if code changed after it.
