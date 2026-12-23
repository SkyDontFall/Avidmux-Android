# Phase check

The last step of every phase in [ROADMAP.md](../ROADMAP.md). Paste the text below into Claude Code when the
phase is built. It asks for the phone first, then tests and fixes until the phase does what
`BUILD_PROMPT.md` and `ROADMAP.md` ask for, and only then marks the phase as done.

The text works for any phase without changes. It must stay under 4,000 characters, the limit of `/goal`.

```text
/goal The current phase operates correctly, and ROADMAP.md shows that phase as "done". Do the loop below until all the END CONDITIONS are true.

DEFINITIONS
- "Current phase": the phase that BUILD_PROMPT.md gives.
- "Requirement": a feature, a rule, or a "done when" condition for the current phase in BUILD_PROMPT.md or ROADMAP.md. The features of all previous phases are also requirements.
- "Bug": a result that does not agree with a requirement.
- "Bug list": the file BUGS.md. Obey the instructions at the top of that file. Fixed bugs are in BUGS_FIXED.md.
- "Check report": the file docs/phase-N-checks.md. N is the number of the current phase.

BEFORE THE LOOP
1. Use the question tool to tell the user to connect the phone. Wait for the answer. Do not start a build or a test before the user answers.
2. Make sure that "adb devices" shows the phone. If it does not, ask the user again.
3. Read BUILD_PROMPT.md, ROADMAP.md, README.md, and the files in docs/. If BUILD_PROMPT.md and ROADMAP.md give different current phases, ask the user.
4. Make sure that all milestones before the phase check are complete. If not, obey the STOP RULE.
5. In the check report, write each requirement and the test that shows the correct result.
6. Read the git history and BUGS_FIXED.md. Add the previous bug fixes to the check report.

LOOP
Step 1: Test.
a. Build the app.
b. Run all the tests in the "Test" section of README.md. Include the tests on the phone.
c. If a requirement has no test, write a test or do a manual check on the phone.
d. Make sure that each previous bug fix removed its bug.
e. Compare each result with its requirement.

Step 2: Record.
a. Write each new bug in the bug list before you change the code.
b. Give the requirement, the steps that cause the bug, the expected result, the actual result, and the status.
c. If a bug occurs again, set its status to "open".

Step 3: Fix.
a. Find the cause of each open bug.
b. Write a test that fails because of the bug, if this is possible.
c. Fix the cause. Do not hide the symptom.
d. Run the test again. Make sure that it passes.
e. Set the status to "fixed". Write the cause and the test name. Move the bug to BUGS_FIXED.md.

Step 4: Report, then repeat.
a. Show the loop number, the test commands, the number of passes and failures, and the open bugs.
b. If you changed code, a bug is open, or a test failed, go to Step 1.

RULES
- Do not remove a test, disable a test, or make a test less strict to get a pass.
- Do not change a requirement.
- Do not add features from a subsequent phase.
- Do not use an emulator result as proof of codec behavior.
- Do not write that a test passed if you did not run it.
- Do not push or merge.
- If the documents call a feature an experiment, its failure does not prevent the end of the phase. Record the result in docs/.

END CONDITIONS
Show the proof of each condition in the conversation:
1. One full loop is complete with no code changes and no new bugs.
2. In that loop, the build and all the necessary tests passed, and the tests on a real phone passed.
3. Each requirement has a test result that agrees with it.
4. The bug list has no open bugs.
5. On the phone, all screens and features operate correctly in landscape mode too.
Only when conditions 1 to 5 are true, update the documents:
6. In ROADMAP.md, the heading of the current phase shows "done" and the date. The text gives the phone model and the known limits.
7. README.md and the check report agree with the test results.

STOP RULE
Stop without the "done" mark if one of these conditions occurs:
- A milestone before the phase check is not complete.
- The user cannot connect a phone, and all other work is complete.
- The same bug stays open after 3 different fixes.
- 20 turns are complete.
Then show the open bugs, the tests that you did not run, and the action that is necessary from the user.
```
