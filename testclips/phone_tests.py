#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Builds the app and both test apps, installs them, and proves that every test ran once on the phone and passed.

    python testclips/phone_tests.py            see the exit codes below
    python testclips/phone_tests.py --list     only the tests found in the code, desktop tests too; needs no phone
    python testclips/phone_tests.py --only ExportTest,PlayTest#veryShortSoundStartsEveryTime
                                               only these classes and tests, with the same proof for each of them

Exit code 0, "ALL PASSED", or "CHOSEN TESTS PASSED" with --only: each of these tests passed, with the committed code.
Exit code 2, "TESTS PASSED, COMMIT NOT PROVEN": they passed, but some code is not committed. Useful while fixing a bug.
Any other exit code: the last lines say what is wrong. Only the tests listed there as VALID PASS passed, with the committed code.

Copy the clips first with push.sh, see "Test" in README.md. $ADB can name the adb to use.
Three lists of tests must agree: those in the code, those that Android's test runner finds without a filter, and those that ran.

The code is read with simple patterns, not a Kotlin compiler. It understands @Test on functions of ordinary classes that are not inside
another class, with arguments, other annotations and comments anywhere between. It stops with a message at what it does not understand:
tests in nested, abstract or open classes (which other classes can inherit), parameterized tests, JUnit 3 classes, @[Test ...], Test
imported under another name, and Java files. If it misses something else, the list of the test runner differs.
"""
import collections
import hashlib
import os
import re
import subprocess
import sys
import tempfile
from collections import Counter
from pathlib import Path

PROJECT = Path(__file__).resolve().parent.parent
# The app is tested as a copy with an ID of its own, so that the installed app keeps its edits and its signature.
RUNNER = "androidx.test.runner.AndroidJUnitRunner"
APKS = {
    "app.reelseam.check": "app/build/outputs/apk/debug/app-debug.apk",
    "app.reelseam.check.test": "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
    "app.avidmuxport.engine.test": "engine/build/outputs/apk/androidTest/debug/engine-debug-androidTest.apk",
}
# Test app, its code, and the class left out as an experiment.
SUITES = [
    ("app.avidmuxport.engine.test", "engine/src/androidTest", "app.avidmuxport.engine.SmartCutTest"),
    ("app.reelseam.check.test", "app/src/androidTest", None),
]

# What engine/ffmpeg/build.sh makes. It goes into the apps, but git ignores it. BUILD_INFO.txt is written last.
FFMPEG = [f"engine/src/main/jniLibs/arm64-v8a/lib{n}.so" for n in ("avutil", "swresample", "swscale", "avcodec", "avformat", "avfilter")]
FFMPEG += ["engine/ffmpeg/out/BUILD_INFO.txt"]

# Where push.sh puts the clips: all of them for the engine, some for the app.
CLIPS = "/sdcard/Android/data/app.avidmuxport.engine.test/files/clips"
APP_CLIPS = "/sdcard/Android/data/app.reelseam.check/files/clips"

COMMENT_OR_STRING = re.compile(r'""".*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\[^\n]+?|[^\'\\\n])\'|/\*.*?\*/|//[^\n]*', re.S)
TEST = re.compile(r"@(?:org\.junit\.)?Test\b")
# From @Test to its function: arguments, other annotations and modifiers may come between.
TO_FUNCTION = re.compile(r"(?:\s*\([^()]*\))?(?:\s+(?:@[\w.:]+(?:\((?:[^()]|\([^()]*\))*\))?|public|open|final|override))*\s+fun\s+(`[^`]+`|\w+)")
CLASS = re.compile(r"^(?:@[\w.:]+(?:\([^()]*\))?[ \t]+)*((?:\w+[ \t]+)*)class\s+(\w+)", re.M)
UNREADABLE = re.compile(r"\bTest\s+as\b|@(?:\w+:)?\[[^\]]*\bTest\b|\bParameterized\b|\bTestCase\b")


def tests_in(source, where=""):
    """The tests in Kotlin code. Stops at what it does not understand, as leaving a test out would hide it."""
    code = COMMENT_OR_STRING.sub(lambda m: '""' if m[0][0] in "\"'" else " ", source)

    def stop(why, at):
        sys.exit(f"{where}: {why}: {code[at:at + 60]!r}")

    if odd := UNREADABLE.search(code):
        stop("this script cannot read such tests", odd.start())
    package = re.search(r"^\s*package\s+([\w.]+)", code, re.M)
    found = []
    for test in TEST.finditer(code):
        function = TO_FUNCTION.match(code, test.end())
        classes = list(CLASS.finditer(code, 0, test.start()))
        if not (package and function and classes):
            stop("cannot read this test", test.start())
        if {"abstract", "open", "sealed"} & set(classes[-1][1].split()):
            stop("other classes can inherit this test", test.start())
        if code.count("{", 0, test.start()) - code.count("}", 0, test.start()) != 1:
            stop("this test is not directly in an ordinary class", test.start())
        found.append(f"{package[1]}.{classes[-1][2]}#{function[1].strip('`')}")
    return found


def tests_in_folder(folder):
    if java := list((PROJECT / folder).rglob("*.java")):
        sys.exit(f"{java[0]}: this script reads only Kotlin")
    return [t for f in sorted((PROJECT / folder).rglob("*.kt")) for t in tests_in(f.read_text("utf-8"), f)]


def results(output):
    """What `am instrument -r` reported: the tests that started, (test, status) for each that ended, and the n of "OK (n tests)"."""
    started, ended, block = [], [], {}
    for line in output.splitlines():
        if m := re.match(r"INSTRUMENTATION_STATUS: (class|test)=(.*)", line):
            block[m[1]] = m[2].strip()
        elif m := re.match(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line):
            if len(block) == 2:
                test = f"{block['class']}#{block['test']}"
                started.append(test) if m[1] == "1" else ended.append((test, int(m[1])))
            block = {}
    ok = re.findall(r"^OK \((\d+) tests?\)\s*$", output, re.M)
    return started, ended, int(ok[0]) if len(ok) == 1 else None


def problems(expected, output):
    """Everything that keeps this output from proving that each expected test ran exactly once and passed."""
    started, ended, ok = results(output)
    names = {-1: "error", -2: "failed", -3: "ignored", -4: "gave up on a condition"}
    found = [f"NOT PASSED {t}: {names.get(s, 'unknown')} (status {s})" for t, s in ended if s != 0]
    done = Counter(t for t, _ in ended)
    found += [f"NOT FINISHED {t}" for t in sorted((Counter(started) - done).elements())]
    found += [f"DID NOT RUN {t}" for t in sorted(set(expected) - set(started) - set(done))]
    found += [f"UNEXPECTED {t}" for t in sorted(set(done) - set(expected))]
    found += [f"RAN {n} TIMES {t}" for t, n in sorted(done.items()) if n > 1]
    found += [f"TWICE IN THE CODE {t}" for t, n in sorted(Counter(expected).items()) if n > 1]
    if ok is None:
        found.append('NO "OK (n tests)" at the end: a test failed, or the run broke off')
    elif ok != len(expected):
        found.append(f'"OK ({ok} tests)", but {len(expected)} were expected')
    return found


def ran_to_the_end(expected, output):
    """Whether the runner itself closed the run, with the right numbers. If the app broke off, any test before that can be the cause."""
    failures = sum(status in (-1, -2) for _, status in results(output)[1])
    n = len(expected)
    end = f"Tests run: {n},  Failures: {failures}" if failures else f"OK ({n} test{'s' if n != 1 else ''})"
    return [line.strip() for line in output.splitlines()].count(end) == 1


def choose(names, tests):
    """The tests that --only names, by class or Class#test, with or without the package. Stops at a name that fits none, or several classes."""
    chosen = set()
    for name in names.split(","):
        fits = [t for t in tests if name and name in (t, t.split("#")[0], t.rsplit(".", 1)[1], t.rsplit(".", 1)[1].split("#")[0])]
        if len({t.split("#")[0] for t in fits}) != 1:
            sys.exit(f"--only: {name!r} is {'in several classes, so add the package' if fits else 'no phone test, or an experiment. See --list'}. No test was run.")
        chosen.update(fits)
    return chosen


def adb(*args):
    try:
        run = subprocess.run([os.environ.get("ADB", "adb"), *args], capture_output=True)
    except FileNotFoundError:
        sys.exit("adb was not found. Put it on the PATH, or name it in $ADB.")
    return (run.stdout + run.stderr).decode("utf-8", "replace").replace("\r\n", "\n").strip()


def git(*args):
    run = subprocess.run(["git", *args], cwd=PROJECT, capture_output=True, text=True, encoding="utf-8")
    if run.returncode:  # Its empty output would look like "nothing uncommitted".
        sys.exit(f"git {args[0]} failed: {run.stderr.strip()}")
    return run.stdout.rstrip()


def state():
    """The commit, what is not committed, and the time and hash of each file. Documents do not change the tests.

    The hash shows an edit whose time was set back, the time shows one that was undone again. Git status can miss both.
    Only an edit that was undone and also had its time set back between two checks stays hidden.
    """
    code = ["--", ".", ":!*.md"]
    written = {}
    names = git("ls-files", "-z", "--cached", "--others", "--exclude-standard", *code).split("\0")
    for folder in ("engine/src/main/jniLibs", "engine/ffmpeg/out"):  # Git ignores these, but they go into the apps.
        names += [f.relative_to(PROJECT).as_posix() for f in (PROJECT / folder).rglob("*") if f.is_file()]
    for name in names:
        file = PROJECT / name
        written[name] = (file.stat().st_mtime_ns, hashlib.sha256(file.read_bytes()).digest()) if file.is_file() else None
    return git("rev-parse", "HEAD"), git("status", "--short", *code), written


def stop_if_changed(before, when):
    now = state()
    if now != before:
        files = sorted(f for f in {**before[2], **now[2]} if before[2].get(f) != now[2].get(f))
        sys.exit(f"\nNOT PROVEN: THE CODE CHANGED {when}: {', '.join(files) or 'other commit or git status'}")


def check_ffmpeg():
    """Stops unless the libraries are those that the build script made from its present text and patches. Gradle only checks that they exist.

    Building them here would need MSYS2 or Linux, and the internet.
    """
    if missing := [f for f in FFMPEG if not (PROJECT / f).is_file()]:
        sys.exit(f"FFmpeg is not built completely: no {', '.join(missing)}. Run engine/ffmpeg/build.sh. No test was run.")
    info = (PROJECT / FFMPEG[-1]).read_text("utf-8")
    noted = {name: digest for digest, name in re.findall(r"^([0-9a-f]{64}) +(\S+)$", info, re.M)}
    script = PROJECT / "engine/ffmpeg"
    files = [script / "build.sh", *sorted((script / "patches").glob("*.patch"))]
    here = {f.relative_to(script).as_posix(): f for f in files} | {Path(f).name: PROJECT / f for f in FFMPEG[:-1]}
    wrong = [n for n in sorted({*noted, *here}) if n not in here or hashlib.sha256(here[n].read_bytes()).hexdigest() != noted.get(n)]
    if wrong:
        sys.exit(f"FFmpeg was not built from this script, or was changed since: {', '.join(wrong)}. Run engine/ffmpeg/build.sh. No test was run.")
    print("FFmpeg was built from this script and these patches:", *info.split("sources:")[0].splitlines(), sep="\n  ")


def check_clips():
    """Stops if a clip on this computer is missing, unknown or older than make.py."""
    run = subprocess.run([sys.executable, str(PROJECT / "testclips/make.py"), "--check"], capture_output=True, text=True)
    if run.returncode:
        sys.exit(f"{run.stdout}{run.stderr}Run testclips/make.py and testclips/push.sh. No test was run.")
    print(f"Clips on this computer: {run.stdout.strip()}")


def clips_on_phone():
    """Returns each clip on the phone that is not the one on this computer. The tests use the copies on the phone."""
    out = PROJECT / "testclips/out"
    made = {f.relative_to(out).as_posix(): hashlib.sha256(f.read_bytes()).hexdigest() for f in out.rglob("*") if f.is_file()}
    found = []
    for folder in (CLIPS, APP_CLIPS):
        listing = adb("shell", f"cd {folder} && find . -type f -exec sha256sum {{}} +")
        there = {name: digest for digest, name in re.findall(r"^([0-9a-f]{64})  \./(.+)$", listing, re.M)}
        # push.sh puts the app's clips into one folder, without "sounds/". A name that several folders have counts as unknown there.
        alone = collections.Counter(n.rsplit("/", 1)[-1] for n in made)
        here = made if folder == CLIPS else {n.rsplit("/", 1)[-1]: digest for n, digest in made.items() if alone[n.rsplit("/", 1)[-1]] == 1}
        # A clip that the app's tests need and do not find makes them fail, so only the engine's list must be complete.
        names = {*there, *here} if folder == CLIPS else there
        wrong = [n for n in sorted(names) if there.get(n) != here.get(n)]
        found += [f"CLIP {folder}/{n}: {'missing' if n not in there else 'unknown' if n not in here else 'old'}" for n in wrong]
        if not there:
            found.append(f"NO CLIPS in {folder}: {listing[-300:]}")
        print(f"{folder}: {len(there)} clips, {len(wrong)} not as on this computer")
    return found


def build():
    """Makes the APKs from the code as it is now. Gradle compares contents, so it makes again exactly what changed."""
    gradle = PROJECT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    tasks = [":app:assembleDebug", ":app:assembleDebugAndroidTest", ":engine:assembleDebugAndroidTest"]
    run = subprocess.run([str(gradle), *tasks, "-PcheckId", "--console=plain"], cwd=PROJECT, capture_output=True)
    if run.returncode:
        sys.exit((run.stdout + run.stderr).decode("utf-8", "replace")[-3000:] + "\nThe build failed. No test was run.")


def hash_on_phone(package):
    paths = re.findall(r"^package:(\S+)", adb("shell", "pm", "path", package), re.M)
    return adb("shell", "sha256sum", paths[0]).split(" ")[0] if len(paths) == 1 else None


def install():
    """Puts the APKs on the phone where it has others, keeping the app's data. Returns what did not work."""
    found = []
    for package, apk in APKS.items():
        built = hashlib.sha256((PROJECT / apk).read_bytes()).hexdigest()
        said = "" if hash_on_phone(package) == built else adb("install", "-r", "-t", str(PROJECT / apk))
        on_phone = hash_on_phone(package)
        print(f"{package}: {built} {'on the phone' if on_phone == built else 'NOT on the phone'}")
        if on_phone != built:
            found.append(f"OLD APP {package}: {said[-300:]}")
    return found


def main():
    if sys.argv[1:] == ["--list"]:
        for folder in ("app/src/test", "engine/src/test", "app/src/androidTest", "engine/src/androidTest"):
            tests = tests_in_folder(folder)
            print(f"{folder}: {len(tests)}", *tests, sep="\n  ")
        return 0
    chosen = None
    if len(sys.argv) == 3 and sys.argv[1] == "--only":
        chosen = choose(sys.argv[2], [t for _, folder, experiment in SUITES for t in tests_in_folder(folder)
                                      if not (experiment and t.startswith(experiment + "#"))])
    elif sys.argv[1:]:
        sys.exit(__doc__)
    before = state()
    check_ffmpeg()
    check_clips()
    if adb("get-state") != "device":
        sys.exit("No phone, or more than one. See: adb devices")

    print(f"Commit {before[0]}, uncommitted except documents: {before[1] or 'nothing'}")
    print(f"Phone with Android {adb('shell', 'getprop', 'ro.build.version.release')}")
    build()
    stop_if_changed(before, "during the build. No test was run")
    print("Built from this code:")
    wrong = install()
    if not wrong and (wrong := clips_on_phone()):
        wrong.append("Run testclips/push.sh. It does not remove unknown clips.")
    print(*wrong, sep="\n")
    if wrong:
        sys.exit("No test was run.")
    logs = Path(tempfile.mkdtemp(prefix="avidmux-phone-"))
    valid = set()
    for app, folder, experiment in SUITES:
        stop_if_changed(before, f"before the tests of {app}")
        in_code = tests_in_folder(folder)
        if chosen is not None and not chosen & set(in_code):
            print(f"\n{app}: no test was chosen")
            continue
        left_out = [t for t in in_code if experiment and t.startswith(experiment + "#")]
        expected = [t for t in in_code if t not in left_out and (chosen is None or t in chosen)]

        # "log" makes the runner name every test it finds, without running any.
        listing = adb("shell", "am", "instrument", "-w", "-r", "-e", "log", "true", f"{app}/{RUNNER}")
        (logs / f"{app}.code.txt").write_text("\n".join(in_code), "utf-8")
        (logs / f"{app}.list.txt").write_text(listing, "utf-8")
        here = [f"LIST: {p}" for p in problems(in_code, listing)]

        which = ["-e", "class", ",".join(expected)] if chosen is not None else ["-e", "notClass", experiment] if experiment else []
        output = adb("shell", "am", "instrument", "-w", "-r", *which, f"{app}/{RUNNER}")
        (logs / f"{app}.run.txt").write_text(output, "utf-8")
        here += problems(expected, output)

        passed = {t for t, s in results(output)[1] if s == 0} & set(expected)
        # A failed test does not take the pass from the others, if the run came to its end. Any other problem does.
        if not before[1] and ran_to_the_end(expected, output) and all(p.startswith(("NOT PASSED ", 'NO "OK')) for p in here):
            valid |= passed
        print(f"\n{app}", f"  in the code:             {len(in_code)}", f"  found by the runner:     {len(set(results(listing)[0]))}",
              f"  left out as experiments: {len(left_out)}", f"  expected to run:         {len(expected)}",
              f"  ran:                     {len(set(results(output)[0]))}", f"  passed:                  {len(passed)}",
              f"  problems:                {len(here)}", *here, sep="\n")
        for t in left_out:
            print(f"  left out: {t}")
        wrong += here
    print(f"\nThe three lists in full: {logs}")
    stop_if_changed(before, "during the tests")
    if wrong:
        print(*[f"VALID PASS {t}" for t in sorted(valid)], sep="\n")
        print(f"NOT PROVEN: {len(wrong)} problems")
        return 1
    if before[1]:
        print("TESTS PASSED, COMMIT NOT PROVEN: some code is not committed")
        return 2
    if chosen is not None:
        print(f"{len(chosen)} tests were chosen. The others were not run")
    print("ALL PASSED" if chosen is None else "CHOSEN TESTS PASSED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
