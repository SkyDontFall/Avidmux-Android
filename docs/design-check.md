# Design check

The step before the [phase check](phase-check.md) in every phase of [ROADMAP.md](../ROADMAP.md). The phase check
asks "does it work?". This one asks "why was it done this way, and is there a better way?". It comes first because it
can change code, which the phase check then tests.

When the features of the phase are built, paste the text below into Claude Code. It follows the rules in the rest of
this file, writes its answers to `docs/design-decisions.md`, asks which improvements to make, and makes only those.
"Keep it as it is" is a good answer if the reason holds.

```text
/goal The design check in docs/design-check.md is complete for the current phase. Read that whole file first and obey it. Do its steps 1 to 5 in order until all the END CONDITIONS are true.

END CONDITIONS
Show the proof of each condition in the conversation:
1. Review: docs/design-decisions.md has all the parts that "Report" asks for. Show the number of files that this run had to read and the number read. They are equal.
2. Choice: the user was asked about each proposed change. No item is "waiting". "Declined" and "later" are complete answers.
3. Improvement: each item that the user chose is "done" or "undone", and each "done" item is committed. If code changed, the build and all no-phone tests passed on the last commit that changed code. Show that commit, the commands and the number of tests passed, failed, skipped, and blocked.

RULES
- Do not change code before the user chooses.
- Do not push or merge.

STOP RULE
Stop if one of these conditions occurs:
- 20 turns are complete.
- The user does not answer the question about the changes.
- A blocked test or a failed commit prevents an END CONDITION.
The check is then not complete. Write that in the report, with the open items, before you stop. Show which END CONDITIONS are open and what the user must do.
```

The pasted text must stay under 4,000 characters, the limit of `/goal`. Add new rules below it, not in it. The end
conditions must stay in it, because `/goal` judges them from the pasted text and the conversation only. A turn is what
`/goal` counts: Claude works, stops, and the goal is judged.

## Definitions

- **Decision:** a choice that had a real alternative and affects behavior, reliability, speed, resources, maintenance or
  platform use. Not names, formatting, or choices that one small edit can reverse.
- **Better:** one or more of these, with no requirement broken:
  - Speed: less waiting for the user.
  - Resources: less memory, battery, storage or APK size.
  - Simplicity: less code, fewer states and special cases, no duplicate or unused code.
  - Structure: clear responsibilities, no tangled dependencies.
  - Reliability: fewer possible failures, easier to test.
  - Platform: Android or a library already used here does it for us.
- **No-phone tests:** the commands in the "Test" section of `README.md` that need no phone.

## Scope

- Start from `git ls-files -co --exclude-standard`. It shows tracked files and new ones. Ignored files are out of
  scope. Also look through `git ls-files -oi --exclude-standard`. If a rule hides a file that the project needs, tell
  the user and add the file to the scope. Build output, test clips, APKs and `local.properties` are ignored on purpose.
- In scope: code, scripts and build files. Out of scope: icons, license texts and generated files such as `gradlew`.
- The `.md` files are read for reasons only. They are not in the scope and are not counted.
- Look at each untracked file. Leave out scratch and temporary files, and record which and why.
- **First run:** read every file in the scope.
- **Later runs:** read only the files changed since the last commit examined, files still "not read", and the files of
  old decisions that are checked again. `git diff --name-status -M <commit>` lists the changed files,
  including staged and other uncommitted edits. Add the new files that are not tracked yet.
- **Deleted and renamed files:** look for both the old and the new path in the decisions of the report. Check each
  decision that names one again, and correct its file list. Deleted files are not counted.
- **Old decisions:** check one again if its files changed, or if its reason may no longer hold, for example after a new
  Android version, library or measurement.
- **"Later" items:** check them again in every run. If an item was already "later" in the run before, ask the user to
  choose it, decline it, or say what it is waiting for.

## Steps

**1. Find.** Read the `.md` files and the git history for reasons, then the files in the scope. List the decisions.

**2. Question.** For each decision, write:

- Why it was done this way, or "reason unknown". Do not invent a reason.
- Whether it is necessary, and whether the reason still holds.
- The strongest practical alternative, with its gains and costs, or "none known".
- The evidence, as "Evidence" below asks.
- The verdict: `keep`, `change`, or `measure first` if the evidence does not settle it.

**3. Challenge.**

- For each `change`, look for a fixed bug or a phone limit that explains the current way.
- For each `keep`, the reason must be more than "it works".
- For each `measure first`, measure, or write what prevents it.
- If the gain is not proven, do not propose the change.

**4. Ask.** Set each `change` to "waiting" and complete the report. Show these items, most useful first, each with its
gain, risk, the files it touches, and the behavior that could be affected. Ask the user which to do with the question
tool. Refused items become "declined", and others not chosen become "later".

**5. Improve.** Do the chosen items one at a time:

- If no test protects the behavior, write one first. If that is not practical, write why and what was checked instead.
- If a file to change already has uncommitted edits, ask the user first, so that they do not end up in the commit.
- Change only the files and behavior named in step 4. If more is needed, ask first. Other ideas go in the report.
- Run the related no-phone tests. If only a phone can test it, note it in the report for the phase check.
- If a test fails and the change cannot be corrected, or the result is not better, undo it and write why.
- Commit only this change, and write the outcome. If the commit fails, keep the change, report the cause, and do not
  start the next item, so that two changes do not mix.

## Evidence

- **Speed and resources** need a measurement.
  - Use the same device, build type, settings, input and method before and after, and record them.
  - Measure at least 5 times each way, and choose the number before the first run. Alternate old and new where that is
    practical, so that heat or background work does not favor one. One run is enough for a value that does not vary, such
    as APK size.
  - Record every result, outliers too. Give the median, lowest and highest.
  - If the ranges overlap, write "not proven with this method". This is a careful rule of this project, not proof that
    there is no gain.
  - One repeat is allowed. Before it starts, write what will be different, the number of runs, and why that can settle
    it. Judge the repeat by its own results only. If the ranges still overlap, the result stays "not proven" in this
    phase.
  - Do not use an emulator for speed or battery.
- **Reliability** needs a test, or the failure shown in the code. If neither is practical, for example for timing, full
  storage or low memory, use logs, a bug report or a documented platform limit, and write why that is enough.
- **Simplicity and structure** need a concrete cost in the code: duplicated logic, extra states, tangled dependencies,
  or the number of places that one change must touch. "Looks cleaner" is not evidence.
- **Documentation** proves only what a platform or library does, not that it is better here.

## Tests

- A pass means that the intended tests really ran and finished without a failure. Exit code 0 is not enough: the tests of
  `app/` skip themselves if the engine library or the clips are missing (`Host.kt`).
- Record the exact commands, and which tests passed, failed, were skipped, filtered out or blocked, with the cause.
- A skipped or blocked no-phone test prevents completion only if code changed. If no code changed, record it, and the
  check can still be complete. A test that needs a phone never prevents completion. The phase check runs it.
- `README.md` decides which tests are required. Compare its list with the tests in the project (`app/src/test`,
  `engine/src/test`, `engine/src/hostTest/cpp`), and record each test that the list misses. Ask the user whether to add
  it, unless the documents call it an experiment, such as `smart_test`.
- Do not make a test less strict.

## Other rules

- Do not change a requirement or what the user sees, unless the user agrees.
- Do not change code only for taste or a possible future need.

## Report

`docs/design-decisions.md` has these parts:

1. The date, the last commit examined, and whether the check is complete. If not, what is open.
2. A table: number, decision, location, verdict, outcome. The outcome is "waiting", "done", "undone", "declined", "later",
   or empty.
3. A short section for each decision, `keep` too: all its files, reason, alternative, evidence, and what happened. Later
   runs use the file list to see which decisions a change affects.
4. The test commands and results, with the commit they ran on. `README.md` at that commit then shows where they came from.
   Results for a single improvement go in the section of its decision. The final results are separate: the build and all
   no-phone tests, run on the last commit that changed code, with no uncommitted code changes. Only these prove the end
   condition.
5. The files that this run had to read, each "read" or "not read", with both counts. Files left out are not counted. List
   the untracked ones that were left out, with the reason.
