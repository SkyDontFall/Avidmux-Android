#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Makes the signing key, and builds and signs the APKs of a release: the shipping APK, the debug APK with the parts for debugging, and the
captions add-on.

The first two are the same app, with the same ID, version and key. Each can replace the other and keeps the app's data. The add-on is an app
of its own with its own version. It has the same key too, as Android lets the app and its add-ons talk only then.

    python tools/release.py make-key FOLDER     once: makes the key in FOLDER, which must be outside this project
    python tools/release.py sign FOLDER         builds the APKs from the committed code and puts them into dist/ (first run captions/get.py)
    python tools/release.py sign --throwaway    the same with a new key that nobody keeps, only for tests

keytool and apksigner ask for the password themselves. This script never sees it, and stores no key, password or path.

FOLDER then holds the key, reelseam.p12. Keep it, with the password, in at least two safe places: without it, no later version can replace
the installed app.
"""
import hashlib
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

PROJECT = Path(__file__).resolve().parent.parent
DIST = PROJECT / "dist"
PACKAGE = "app.reelseam"
ADD_ON = "app.reelseam.captions"
KEY, ALIAS = "reelseam.p12", "reelseam"
# The key that Android's tools made on this computer. Gradle signs debug builds with it.
DEBUG_KEY = Path.home() / ".android/debug.keystore"
# The debug key of every Android computer has this password. It is not a secret.
DEBUG_KEY_OPTIONS = ["--ks", str(DEBUG_KEY), "--ks-pass", "pass:android", "--ks-key-alias", "androiddebugkey"]
# Android 10, the oldest that the app runs on.
FIRST_ANDROID = "29"


def sdk():
    folder = os.environ.get("ANDROID_HOME")
    local = PROJECT / "local.properties"
    if not folder and local.is_file() and (m := re.search(r"^sdk\.dir=(.*)$", local.read_text("utf-8"), re.M)):
        folder = m[1].strip().replace("\\:", ":").replace("\\\\", "\\")
    if not folder:
        sys.exit("Set ANDROID_HOME to the Android SDK.")
    return Path(folder)


def tools():
    """The newest build tools."""
    found = [d for d in (sdk() / "build-tools").iterdir() if re.fullmatch(r"[\d.]+", d.name)]
    return max(found, key=lambda d: [int(n) for n in d.name.split(".")])


def java(name):
    home = os.environ.get("JAVA_HOME")
    return str(Path(home) / "bin" / name) if home else name


def run(*command, **options):
    """Shows what the program says and lets it ask questions. Stops if it fails."""
    if subprocess.run([str(c) for c in command], **options).returncode:
        sys.exit(f"{Path(str(command[0])).name} failed. Nothing was put into dist/.")


def read(*command):
    done = subprocess.run([str(c) for c in command], cwd=PROJECT, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if done.returncode:
        sys.exit(f"{Path(str(command[0])).name} failed: {(done.stdout + done.stderr)[-2000:]}")
    return done.stdout


def apksigner(*options):
    return [java("java"), "-jar", tools() / "lib/apksigner.jar", *options]


def make_key(folder, *password):
    """With [password], the options that say it, nothing is asked. Only for throwaway keys."""
    key = folder / KEY
    if PROJECT == folder or PROJECT in folder.parents:
        sys.exit("The key must not be inside the project, which is public. Choose another folder.")
    if key.exists():
        sys.exit(f"{folder} already holds a key. This script never replaces one.")
    folder.mkdir(parents=True, exist_ok=True)
    storepass = ["-storepass", password[0]] if password else []
    if not password:
        print("Choose a password for the key, with at least 6 characters. You do not see it while you type.\n", flush=True)
    run(java("keytool"), "-genkeypair", "-keystore", key, "-storetype", "PKCS12", "-alias", ALIAS, "-keyalg", "RSA", "-keysize", "4096",
        "-validity", "36500", "-dname", "CN=ReelSeam", *storepass)
    print(f"\nDone. Copy {key} to a second safe place, and keep the password there too.")


def libraries(apk):
    with zipfile.ZipFile(apk) as z:
        return {n: hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist() if n.startswith("lib/")}


def describe(apk):
    text = read(tools() / ("aapt2.exe" if os.name == "nt" else "aapt2"), "dump", "badging", apk)
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", text, re.M)
    return package[1], int(package[2]), package[3], "application-debuggable" in text


def permissions(apk):
    """Those that it asks for, without the one that AndroidX makes for each app itself."""
    text = read(tools() / ("aapt2.exe" if os.name == "nt" else "aapt2"), "dump", "permissions", apk)
    return {p for p in re.findall(r"uses-permission[^:]*: name='([^']+)'", text) if "DYNAMIC_RECEIVER" not in p}


def speech_parts(apk):
    """What there is of the speech engine and its models."""
    with zipfile.ZipFile(apk) as z:
        return {n for n in z.namelist() if re.search(r"whisper|ggml|(speech|voice)\.bin", n) or n.startswith("lib/") and b"ggml_" in z.read(n)}


def certificates(apk):
    text = read(*apksigner("verify", "--print-certs", "--verbose", "--min-sdk-version", FIRST_ANDROID, apk))
    return re.findall(r"certificate SHA-256 digest: ([0-9a-f]{64})", text)


def check(condition, what):
    if not condition:
        sys.exit(f"WRONG: {what}. Nothing was put into dist/.")
    print(f"  ok: {what}")


def sign(folder, *password):
    if not (folder / KEY).is_file():
        sys.exit(f"{folder} does not hold {KEY}. See: python tools/release.py")
    if dirty := read("git", "status", "--short", "--", ".", ":!*.md"):
        sys.exit(f"Some code is not committed, so nobody could tell what is in the APKs:\n{dirty}")
    # Git ignores the FFmpeg libraries, so the commit says nothing about them.
    sys.path.insert(0, str(PROJECT / "testclips"))
    import phone_tests
    phone_tests.check_ffmpeg()
    commit = read("git", "rev-parse", "HEAD").strip()
    gradle = PROJECT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    # Without the clean, Gradle changes the old APK in place and can leave many megabytes of nothing in it.
    run(gradle, ":app:clean", ":captions:clean", ":app:assembleDebug", ":app:assembleRelease", ":captions:assembleRelease", "--console=plain", "-q", cwd=PROJECT)
    outputs = PROJECT / "app/build/outputs"
    built = {"shipping": outputs / "apk/release/app-release-unsigned.apk", "debug": outputs / "apk/debug/app-debug.apk",
             "captions": PROJECT / "captions/build/outputs/apk/release/captions-release-unsigned.apk"}
    with tempfile.TemporaryDirectory() as temp:
        shipping, debug, captions = (Path(temp) / f"{kind}.apk" for kind in built)
        for (kind, apk), signed in zip(built.items(), (shipping, debug, captions)):
            if not password:
                print(f"Type the password of the key, for the {kind} APK.", flush=True)
            # Gradle has signed the debug APK with the debug key. This replaces that signature.
            run(*apksigner("sign", "--ks", folder / KEY, "--ks-key-alias", ALIAS, *(["--ks-pass", f"pass:{password[0]}"] if password else []),
                           "--min-sdk-version", FIRST_ANDROID, "--v4-signing-enabled", "false", "--out", signed, apk))
        print(f"All APKs come from commit {commit}:")
        name, code, version, debuggable = describe(shipping)
        check(name == PACKAGE and not debuggable, f"the shipping APK is {PACKAGE} and cannot be debugged")
        check(describe(debug) == (PACKAGE, code, version, True), f"the debug APK is the same app and can be debugged, and both have version {version} ({code})")
        ours = certificates(shipping)
        check(len(ours) == 1 and ours != certificates(built["debug"]), f"the shipping APK is signed with one key, and it is not the debug key: {ours[0]}")
        check(certificates(debug) == ours, "the debug APK is signed with the same key, so each can replace the other")
        check(libraries(shipping) == libraries(debug) != {}, f"both hold the same {len(libraries(debug))} native libraries")
        add_on, add_on_code, add_on_version, debuggable = describe(captions)
        check(add_on == ADD_ON and not debuggable, f"the add-on is {ADD_ON}, version {add_on_version} ({add_on_code}), and cannot be debugged")
        check(certificates(captions) == ours, "the add-on is signed with the same key, without which the app would not use it")
        check(permissions(captions) == set(), "the add-on asks for no permission")
        check(not any("android.permission.INTERNET" in permissions(apk) for apk in (shipping, debug)), "the app cannot use the internet")
        check(permissions(shipping) >= {f"{PACKAGE}.permission.ADD_ON"}, "the app may use its add-ons")
        check(not speech_parts(shipping) and not speech_parts(debug), "the app holds no speech engine and no model")
        check({"assets/speech.bin", "assets/voice.bin"} <= speech_parts(captions), "the add-on holds them")
        for signed in (shipping, debug, captions):
            run(tools() / ("zipalign.exe" if os.name == "nt" else "zipalign"), "-c", "-P", "16", "4", signed, stdout=subprocess.DEVNULL)
            check(True, f"the {signed.stem} APK is aligned for 16 KB pages")
        DIST.mkdir(exist_ok=True)
        kind = "-throwaway-key" if password else ""
        for apk, to in ((shipping, f"ReelSeam-{version}{kind}.apk"), (debug, f"ReelSeam-{version}{kind}-debug.apk"), (captions, f"ReelSeam-Captions-{add_on_version}{kind}.apk")):
            shutil.copyfile(apk, DIST / to)
            print(f"dist/{to}: {apk.stat().st_size:,} bytes, SHA-256 {hashlib.sha256((DIST / to).read_bytes()).hexdigest()}")
        # Turns the line numbers of crash reports back into those of the source.
        shutil.copyfile(outputs / "mapping/release/mapping.txt", DIST / f"ReelSeam-{version}{kind}-mapping.txt")


def main():
    match sys.argv[1:]:
        case ["make-key", folder] if not folder.startswith("-"):
            make_key(Path(folder).expanduser().resolve())
        case ["sign", "--throwaway"]:
            with tempfile.TemporaryDirectory() as folder:
                make_key(Path(folder).resolve(), "throwaway")
                sign(Path(folder).resolve(), "throwaway")
        case ["sign", folder] if not folder.startswith("-"):
            sign(Path(folder).expanduser().resolve())
        case _:
            sys.exit(__doc__)


if __name__ == "__main__":
    main()
