# Design check

**Archived on 27 December 2026. Not in use.** The user decided that phases no longer end with this check. Do not follow this file unless the
user asks for it. The paths in the text to paste are those from before the move.

The step before the [phase check](phase-check.md) in every phase of [ROADMAP.md](../../ROADMAP.md). The phase check
asks "does it work?". This one asks "why was it done this way, and is there a better way?". It comes first because it
can change code, which the phase check then tests. "Keep it as it is" is a good answer if the reason holds.

It has two parts, each with its own text to paste into Claude Code when the features of the phase are built:

1. **Review** questions the decisions and writes `docs/design-decisions.md`. It changes no code and asks nothing, so
   it can run while you are away.
2. **Improvement** asks which changes to make, and makes only those. You must be there to answer. It is not needed if
   the review has nothing to ask, unless you want to measure items that need a phone.

If a part stops before it is complete, paste the same text again. It continues from `docs/design-decisions.md`.

## Text for the review

```text
/goal The review part of docs/design-check.md is complete for the current phase. Read that whole file first and obey it. Do its steps 1 to 5 in order until all the END CONDITIONS are true.

END CONDITIONS
Show the proof of each condition in the conversation:
1. Files: show the output count of the scope command, the number of files that this review had to read, and the number read. The last two are equal.
2. Decisions: show the number of decisions, and the number with each verdict (keep, change, measure first, removed). Each decision that is not "removed" has all the parts that step 3 asks for.
3. Evidence: for each "change", show its evidence in one or two lines. No emulator result is evidence for speed or battery.
4. Tests: show which tests in the project the list in README.md misses, or "none".
5. Report: docs/design-decisions.md has all the parts that "Report" asks for and is committed. Show that commit, the files in it, and "git status --short". The review changed no other file.

RULES
- Do not change code. Do not ask the user to choose changes. The improvement part does both.
- Do not invent a reason, a measurement or a test result.
- Do not propose a change only for taste or a possible future need.
- Do not push or merge.

STOP RULE
Stop if one of these conditions occurs:
- 20 turns are complete.
- A failed commit or a missing file prevents an END CONDITION.
The review is then not complete. Write in the report what is open, and commit the report if possible. Show which END CONDITIONS are open and what the user must do.
```

## Text for the improvement

```text
/goal The improvement part of docs/design-check.md is complete for the current phase. Read that whole file and docs/design-decisions.md first and obey them. Do steps 6 to 8 in order until all the END CONDITIONS are true.

END CONDITIONS
Show the proof of each condition in the conversation:
1. Choice: the user was asked about each proposed change and each open question. No item is "waiting". "Declined" and "later" are complete answers.
2. Improvement: each item that the user chose is "done" or "undone". Show the commit of each "done" item and the files in it.
3. Tests: show whether code changed, as "Definitions" says. If it did, the app build and the no-phone tests that the changes can affect passed on the last commit that changed code, with no uncommitted changes to files in the scope. Show that commit, "git status --short", the commands, and the number of tests passed, failed, skipped and blocked. Failed, skipped and blocked are 0.
4. Report: docs/design-decisions.md gives the outcomes and test results, and is committed. Show that commit.

RULES
- Do not change code before the user chooses.
- Do not change a requirement or what the user sees, unless the user agrees.
- Do not change code only for taste or a possible future need.
- Do not make a test less strict.
- Do not push or merge.

STOP RULE
Stop if one of these conditions occurs:
- The review is not complete.
- 20 turns are complete.
- The user does not answer a question.
- A failed or blocked test, or a failed commit, prevents an END CONDITION.
The check is then not complete. Write in the report what is open, and commit the report if possible. Show which END CONDITIONS are open and what the user must do.
```

Each text must stay under 4,000 characters, the limit of `/goal`. `/goal` judges only from the pasted text and the
conversation, so a rule that it must judge belongs in the text, and the details belong below. A turn is what `/goal`
counts: Claude works, stops, and the goal is judged. One turn can hold much work.

## Definitions

- **Check:** the review and the improvement of one phase, however often either is continued.
- **Decision:** a choice that had a real alternative and affects behavior, reliability, speed, resources, maintenance or
  platform use. Not names, formatting, or choices that one small edit can reverse. Join choices that stand or fall
  together into one decision. Examples from this project:
  - The engine is C++ behind a JNI boundary (`Native.kt`, `jni.cpp`), not Kotlin.
  - FFmpeg decodes in software, and the phone's encoder (`*_mediacodec`) re-encodes.
  - A project file has a version number, and a newer version is refused.
  - A track's shift is kept in whole milliseconds.
  - Not a decision: the color of a button, the name of a function, or how a file is split into helpers.
- **Better:** one or more of these, with no requirement broken:
  - Speed: less waiting for the user.
  - Resources: less memory, battery, storage or APK size.
  - Simplicity: less code, fewer states and special cases, no duplicate or unused code.
  - Structure: clear responsibilities, no tangled dependencies.
  - Reliability: fewer possible failures, easier to test.
  - Platform: Android or a library already used here does it for us.
- **Code changed:** files in the scope differ between the commit before the first improvement and the last commit. If every
  item was undone and nothing differs, code did not change, and step 8 needs no build or tests.
- **Possible future need:** something that no document asks for. A requirement that `ROADMAP.md` writes down for a later phase
  is not one. It counts if the current way would block it, or would have to be undone for it: name the requirement. Building
  the later feature itself is still not part of this check.
- **No-phone tests:** the commands in the "Test" section of `README.md` that need no phone.

## Scope

This command lists the files in scope, tracked and new ones. Its count is the one to report. Run it in Bash:

```bash
git ls-files -co --exclude-standard -- . ':!*.md' ':!LICENSE' ':!app/src/main/assets/licenses' \
  ':!app/src/main/res/drawable*' ':!app/src/main/res/mipmap*' ':!gradlew' ':!gradlew.bat' ':!*.jar' \
  ':!avidemux-explained.html'
```

- **In scope:** all Kotlin, C++, Python and shell files, tests too; `AndroidManifest.xml` and `res/values/`; the patches
  in `engine/ffmpeg/patches/`; the build files, with `gradle.properties`, `libs.versions.toml` and
  `gradle-wrapper.properties`; `robolectric.properties`, `.gitignore` and `.gitattributes`.
- **Out of scope:** icons, license texts, the generated `gradlew` files and wrapper `.jar`, and `avidemux-explained.html`,
  which explains Avidemux and is not part of the app. The `.md` files are read for reasons only and are not counted.
- A new kind of file is in scope until the command leaves it out. If it should be left out, change the command here.
- **Untracked files:** look at each one. Leave out scratch and temporary files, and record which and why. A deleted file
  that `git ls-files` still lists is not counted.
- **Ignored files** are out of scope. Look through `git ls-files -oi --exclude-standard --directory`. If a rule hides a
  file that the project needs, add the file to the scope and write a question for the user. Build output, test clips,
  APKs and `local.properties` are ignored on purpose.

Which of these files a review must read:

- **First review:** all of them. Also do this if `docs/design-decisions.md` is missing, or if the last commit examined no
  longer exists (`git cat-file -e <commit>^{commit}` fails). In the second case, keep the old decisions and outcomes and
  check each one again.
- **Later or continued review:** only these.
  - Files changed since the last commit examined. `git diff --name-status -M <commit>` lists them, including staged and
    other uncommitted edits. Add the new files that are not tracked yet.
  - Files still "not read".
  - Files that directly call or use what changed, if its behavior, signature or data format changed.
  - The files of old decisions that are checked again.
- **Deleted and renamed files:** look for both the old and the new path in the decisions of the report. Check each
  decision that names one again, and correct its file list. If the code of a decision is gone and did not move elsewhere,
  set its verdict to `removed`, clear an open outcome and write which commit removed it. Deleted files are not counted.
- **Old decisions:** check one again if its files changed, if something it depends on changed, or if its reason may no
  longer hold, for example after a new Android version, library or measurement.
- **"Later" items:** check them again in every new check. If the verdict is still `change`, the outcome becomes
  "waiting" again, so that the improvement asks about it. Note that it was "later" before. If the verdict is no longer
  `change`, clear the outcome and write why.

## Steps of the review

**1. Prepare.** Run `git status --short` and record it. Uncommitted edits do not stop the review: read the files as they
are, and list in the report the ones in scope that had uncommitted edits. If the report exists, read it and find out what is
still open. Then make the list of files to read, and go through it by area, so that a stopped review leaves whole areas done:
`engine/`, then `app/`, then build files and scripts. Mark files as "read" in the report after each area.

**2. Find.** Read the `.md` files and the git history for reasons, then the files on the list. List the decisions.

**3. Question.** For each decision, write:

- Why it was done this way, or "reason unknown". Do not invent a reason.
- Whether it is necessary, and whether the reason still holds.
- The strongest practical alternative, with its gains and costs, or "none known".
- The evidence, as "Evidence" below asks.
- The verdict: `keep`, `change`, or `measure first` if the evidence does not settle it.

An unknown reason is neither for nor against a decision. Judge it by what can be shown today: `keep` if it has a present
benefit or no better alternative is known, `change` if the evidence proves a gain, otherwise `measure first`.

**4. Challenge.**

- For each `change`, look for a fixed bug or a phone limit that explains the current way.
- For each `keep`, the reason must be more than "it works".
- For each `measure first`, measure, or write what prevents it. A trial version for this goes in a temporary git
  worktree outside the project folder, is never committed, and is removed afterwards.
  - A worktree has no ignored files. Copy the ones it needs: `local.properties`, `engine/src/main/jniLibs/`,
    `engine/ffmpeg/out/` and `testclips/out/`. Do not link them, so that the trial cannot change or delete the originals.
  - It has no uncommitted edits either, so build both the old and the new version from the same commit.
  - Give `run.sh` a folder of its own for each version, such as `OUT=/tmp/avidmux-trial`. By default all copies of the
    project share one, and `run.sh` could reuse object files of the other version.
  - Do not install anything on a phone during the review, and do not run tests on one. That could replace the user's app or
    delete its data, and nobody is there to agree. An item that needs a phone stays `measure first`.
- If the gain is not proven, do not propose the change. An item that stays `measure first` does not prevent completion.

**5. Report.** Set each `change` to "waiting", but leave a "declined" one as it is if nothing about it changed. List for
each one the gain, the risk, the behavior that could be affected, and all files to change: code, tests, and documents
that would no longer be true, such as `README.md` or `docs/phase-N-checks.md`. Complete the report and commit only that
file, by name: `git add docs/design-decisions.md`, then `git commit --only docs/design-decisions.md`. This leaves out what the
user has staged. If nothing is "waiting" and there is no question for the user, write that the check is complete. Name the items
that need a phone, if any: the improvement can still be run to measure them.

## Steps of the improvement

**6. Ask.** Show the "waiting" items, most useful first, with what step 5 listed. Ask the user which to do with the
question tool, and ask the open questions of the report. Refused items become "declined", and others not chosen become
"later". If one was "later" before, ask what it is waiting for and write it in the notes.

If items need a phone and one is connected, offer to measure them. Items not measured do not prevent completion.

- Say first that `adb install -r` replaces the installed app with a trial version. It keeps the app's data, but uninstalling
  deletes it, so never uninstall the app without asking. Measure only if the user agrees.
- Build the trial by the worktree rules of step 4: copied ignored files, the same commit for both versions, a separate `OUT`,
  and removed afterwards.
- When done, install the version from the project folder again, and tell the user.
- Ask about each change that the measurement proves.

If the user chose at least one item, run `git status --short`. If files in scope have uncommitted edits, ask the user what to
do with them, because the final tests need those files committed. Edits to `.md` files do not affect the tests and can stay,
but must not end up in a commit of this check unless the user agrees. If no item was chosen, uncommitted edits do not matter.

**7. Improve.** Write the current commit in the report as the start of the improvement, unless a stopped improvement of this
check already did. Do the chosen items one at a time:

- If no test protects the behavior, write one first. If that is not practical, write why and what was checked instead.
- If a file to change already has uncommitted edits, documents too, ask the user first, so that they do not end up in the
  commit.
- Change only the files and behavior listed in step 5. If more is needed, ask first. Other ideas go in the report.
- Run the related no-phone tests. If only a phone can test it, note it in the report for the phase check.
- If a test fails and the change cannot be corrected, or the result is not better, undo it and write why.
- Commit only this change, with its tests and documents, and write the outcome. Name the files in the commit command; never
  use `git add -A` or `git commit -a`. If the commit fails, keep the change, report the cause, and do not start the next
  item, so that two changes do not mix.

**8. Verify and close.**

- If code changed, run `./gradlew :app:assembleDebug` and the no-phone tests that the changes can affect, as "What to test" in
  [phase-check.md](phase-check.md#what-to-test) says, on the last commit that changed code.
- If something fails, find the item that caused it. Correct it with a new commit if the files listed for that item are
  enough. Otherwise undo it with `git revert`, set it to "undone" and write why. If later items build on it, or the revert
  conflicts, tell the user which ones and ask whether to undo them too, newest first. Do not rewrite commits. Then do all of
  this step again.
- If it fails without the improvements too, it is an older bug. Write it in `BUGS.md`, stop, and tell the user.
- An earlier phone result no longer counts if a change can affect it in the app or in its test on the phone, also when the
  phase check had already begun. That is Kotlin or C++ code, resources, the manifest, the FFmpeg build, the clips, the code in
  `androidTest`, and any dependency or build setting that affects these. Changes to only comments, desktop tests or their
  dependencies, scripts that do not make one of these, or documents do not count. The other phone results stay valid. Write
  in the report which ones no longer count, and in `docs/phase-N-checks.md` if it exists. If that file has uncommitted edits, ask the
  user first whether they may go into the same commit. If not, write it only in the report. The phase check then runs
  only those again.
- Complete the report. Commit it and, if this step changed it, `docs/phase-N-checks.md`, both by name. This commit
  changes no code, so the test results still hold.

## Evidence

- **Speed and resources** need a measurement.
  - Use the same device, build type, settings, input and method before and after, and record them.
  - Before the first run, choose the number of runs, at least 7 each way, and the smallest gain that is worth the change,
    normally 10%. Alternate old and new where that is practical, so that heat or background work does not favor one. One run
    is enough for a value that does not vary, such as APK size.
  - Before the counted runs, do one warm-up run each way. Record it as "warm-up", but do not count it. If the cold start
    itself is measured, make every run a cold one instead.
  - Record every result, outliers too. Give the median, lowest and highest of the counted runs.
  - The gain is proven if the median improves by at least the chosen gain, and the ranges do not overlap when the single
    worst new result and the single best old result are left out. So one unusually slow new run or one
    unusually fast old run does no harm. With 7 runs each way, equal versions would pass the second condition by chance
    about once in 70 times; with 5 it would be once in 10.
  - Otherwise write "not proven with this method". That is not proof that there is no gain.
  - One repeat is allowed. Before it starts, write what will be different, the number of runs, and why that can settle
    it. Judge the repeat by its own results only. If it proves nothing either, the result stays "not proven" in this phase.
  - On a phone, heat and background work can change the speed by more than the gain. Close other apps, leave the screen and the
    charger the same for all runs, and let the phone cool down between runs until `adb shell dumpsys thermalservice` shows status
    0. If the runs of one version still differ by more than the chosen gain, the method cannot settle it: "not proven".
  - Battery use is not measured with short runs. Use one long job, such as exports repeated for at least 30 minutes, unplugged and
    with the same screen brightness, once or more each way. Compare the charge used (`adb shell dumpsys batterystats`, over Wi-Fi). If
    that is not practical, compare the processor time of the app, and call it that, not battery use.
  - Do not use an emulator for speed or battery.
  - A desktop measurement proves a gain only for what runs on the desktop, such as builds, scripts and tests. For code that
    runs on the phone, record it as "desktop only". It can show what is worth measuring, but does not prove a gain.
  - An item that needs a phone stays `measure first` in the review, with "needs a phone" in its notes. Step 6 can offer to
    measure it.
- **Reliability** needs a test, or the failure shown in the code. If neither is practical, for example for timing, full
  storage or low memory, use logs, a bug report or a documented platform limit, and write why that is enough.
- **Simplicity and structure** need a concrete cost in the code: duplicated logic, extra states, tangled dependencies,
  or the number of places that one change must touch. "Looks cleaner" is not evidence.
- **Documentation** proves only what a platform or library does, not that it is better here.

## Tests

- A pass means that the intended tests really ran and finished without a failure. Exit code 0 is not enough: the tests of
  `app/` skip themselves if the engine library or the clips are missing (`Host.kt`), unless Gradle gets `-PrequireHostTests`.
- **Gradle tests:** run them with `--rerun`, and those of `app/` with `-PrequireHostTests` too:
  `./gradlew :app:testDebugUnitTest --rerun -PrequireHostTests`. Missing or old inputs then are failures. Otherwise Gradle can
  reuse an old result, and it does not notice new clips. Read the counts from `tests`, `skipped`, `failures` and `errors` in
  `app/build/test-results/testDebugUnitTest/*.xml` and the same folder in `engine/`.
- **`run.sh` tests:** the last line gives the counts. `run.sh` fails if a clip or test has no result, for example after a crash.
  "Not applicable" means that the clip has nothing to check in this test. It is not a skipped test.
- **Clips:** `python testclips/make.py --check` finds clips that are missing or older than the script. If there are any, run
  `make.py` without a name filter. This makes all clips again. Give it `--ffmpeg <path>` if `ffmpeg` is not on the `PATH`, and `--font <path>` if there is no
  `C:/Windows/Fonts/arial.ttf`. The exit code must be 0 and no line may start with `FAIL`.
- **Engine library:** after a change to the C++ code, run `run.sh library` again before the tests of `app/`.
- `run.sh` uses the desktop's FFmpeg, not the one that `engine/ffmpeg/build.sh` builds for the phone. Its version, codecs and
  patches can differ, and MediaCodec does not run there. Record the desktop version (`pkg-config --modversion libavcodec`).
  A change to `engine/ffmpeg/` or to code that uses MediaCodec needs the phone check.
- Record the exact commands, and which tests passed, failed, were skipped, filtered out or blocked, with the cause.
- A skipped or blocked no-phone test prevents completion only if code changed. A test that needs a phone never prevents
  completion. The phase check runs it.
- `README.md` decides which tests are required. Compare its list with the tests in the project (`app/src/test`,
  `engine/src/test`, `engine/src/hostTest/cpp`, and for the phone `app/src/androidTest` and `engine/src/androidTest`), and record each test that the list misses. Write a question for the user
  whether to add it, unless the documents call it an experiment, such as `smart_test`. `engine/src/hostTest/jni` has no tests:
  it stands in for Android in the engine library, but it is in scope like all code.

## Report

`docs/design-decisions.md` has these parts:

1. The date, the phase, the last commit examined, and whether the review and the whole check are complete. If not, what is
   open. The last commit examined is the one checked out when the files were read. If code was improved, also the commit
   at the start of the improvement. Do not move the last commit examined forward after the improvement: the next review
   then reads the improved code too, which no review has seen.
2. A table: number, decision, location, verdict, outcome, notes. The outcome is "waiting", "done", "undone", "declined",
   "later", or empty. The notes say what a "later" or `measure first` item is waiting for.
3. A short section for each decision, `keep` too: all its files, reason, alternative, evidence, and what happened. For a
   `change`, also what step 5 lists. Later reviews use the file list to see which decisions a change affects.
4. Questions for the user, each with the answer once given.
5. The test commands and results, with the commit they ran on. `README.md` at that commit then shows where they came from.
   Results for a single improvement go in the section of its decision. The final results of step 8 are separate. Only
   these prove the end condition.
6. The files that this review had to read, each "read" or "not read", with both counts. Files left out are not counted.
   List the untracked ones that were left out, with the reason, and the files in scope that had uncommitted edits.
