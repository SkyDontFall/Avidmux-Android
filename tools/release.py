#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Makes the signing key, and builds and signs the two APKs of a release.

    python tools/release.py make-key FOLDER     once: makes the key and the proof in FOLDER, which must be outside this project
    python tools/release.py sign FOLDER         builds both APKs from the committed code and puts them into dist/
    python tools/release.py sign --throwaway    the same with a new key that nobody keeps, only for tests

keytool and apksigner ask for the password themselves. This script never sees it, and stores no key, password or path.

FOLDER then holds two files. Keep both, with the password, in at least two safe places:
    avidmuxport.p12     the key. Without it, no later version can replace the installed app.
    avidmuxport.proof   says that the new key follows the debug key of versions 0.1 to 0.3. Each release needs it, so that phones which had
                        such a version accept the update and keep its data. It is not secret.

The debug key is the one that Android's tools made on the computer that built those versions (~/.android/debug.keystore).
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
SHIPPING, DEBUG = "app.avidmuxport", "app.avidmuxport.debug"
# The last version with the debug key. It is also on the releases page of the project.
BEFORE = DIST / "AvidmuxPort-0.3.0-debug.apk"
KEY, PROOF, ALIAS = "avidmuxport.p12", "avidmuxport.proof", "avidmuxport"
DEBUG_KEY = Path.home() / ".android/debug.keystore"
# The debug key of every Android computer has this password. It is not a secret.
DEBUG_KEY_OPTIONS = ["--ks", str(DEBUG_KEY), "--ks-pass", "pass:android", "--ks-key-alias", "androiddebugkey"]
# From Android 10 on, the oldest that the app runs on, only the new key counts.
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
    key, proof = folder / KEY, folder / PROOF
    if PROJECT == folder or PROJECT in folder.parents:
        sys.exit("The key must not be inside the project, which is public. Choose another folder.")
    if key.exists() or proof.exists():
        sys.exit(f"{folder} already holds a key or a proof. This script never replaces one.")
    if not DEBUG_KEY.is_file():
        sys.exit(f"{DEBUG_KEY} is missing. The key must be made on the computer that built versions 0.1 to 0.3.")
    folder.mkdir(parents=True, exist_ok=True)
    storepass = ["-storepass", password[0]] if password else []
    if not password:
        print("Choose a password for the key, with at least 6 characters. You do not see it while you type.\n", flush=True)
    run(java("keytool"), "-genkeypair", "-keystore", key, "-storetype", "PKCS12", "-alias", ALIAS, "-keyalg", "RSA", "-keysize", "4096",
        "-validity", "36500", "-dname", "CN=AvidmuxPort", *storepass)
    if not password:
        print("\nNow type the same password once more, to make the proof.\n", flush=True)
    run(*apksigner("rotate", "--out", proof, "--old-signer", *DEBUG_KEY_OPTIONS, "--set-rollback", "false",
                   "--new-signer", "--ks", key, "--ks-key-alias", ALIAS, *(["--ks-pass", f"pass:{password[0]}"] if password else [])))
    print(f"\nDone. Copy both files in {folder} to a second safe place, and keep the password there too.")


def libraries(apk):
    with zipfile.ZipFile(apk) as z:
        return {n: hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist() if n.startswith("lib/")}


def describe(apk):
    text = read(tools() / ("aapt2.exe" if os.name == "nt" else "aapt2"), "dump", "badging", apk)
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", text, re.M)
    return package[1], int(package[2]), package[3], "application-debuggable" in text


def certificates(apk):
    text = read(*apksigner("verify", "--print-certs", "--verbose", "--min-sdk-version", FIRST_ANDROID, apk))
    return re.findall(r"certificate SHA-256 digest: ([0-9a-f]{64})", text)


def check(condition, what):
    if not condition:
        sys.exit(f"WRONG: {what}. Nothing was put into dist/.")
    print(f"  ok: {what}")


def sign(folder, *password):
    if not (folder / KEY).is_file() or not (folder / PROOF).is_file():
        sys.exit(f"{folder} does not hold both {KEY} and {PROOF}. See: python tools/release.py")
    if dirty := read("git", "status", "--short", "--", ".", ":!*.md"):
        sys.exit(f"Some code is not committed, so nobody could tell what is in the APKs:\n{dirty}")
    commit = read("git", "rev-parse", "HEAD").strip()
    gradle = PROJECT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    run(gradle, ":app:assembleDebug", ":app:assembleRelease", "--console=plain", "-q", cwd=PROJECT)
    outputs = PROJECT / "app/build/outputs"
    debug, unsigned = outputs / "apk/debug/app-debug.apk", outputs / "apk/release/app-release-unsigned.apk"
    with tempfile.TemporaryDirectory() as temp:
        signed = Path(temp) / "signed.apk"
        if not password:
            print("Type the password of the key.", flush=True)
        run(*apksigner("sign", "--ks", folder / KEY, "--ks-key-alias", ALIAS, *(["--ks-pass", f"pass:{password[0]}"] if password else []),
                       "--lineage", folder / PROOF, "--rotation-min-sdk-version", FIRST_ANDROID, "--min-sdk-version", FIRST_ANDROID,
                       # Types 1 and 2 would need the old key as well. Android 9 and newer read type 3.
                       "--v1-signing-enabled", "false", "--v2-signing-enabled", "false", "--v4-signing-enabled", "false",
                       "--out", signed, unsigned))
        print(f"Both APKs come from commit {commit}:")
        name, code, version, debuggable = describe(signed)
        check(name == SHIPPING and not debuggable, f"the shipping APK is {SHIPPING} and cannot be debugged")
        check(describe(debug) == (DEBUG, code, version, True), f"the debug APK is {DEBUG}, and both have version {version} ({code})")
        ours, old = certificates(signed), certificates(debug)
        check(len(ours) == 1 and ours != old, f"the shipping APK is signed with one key, and it is not the debug key: {ours[0]}")
        lineage = read(*apksigner("lineage", "--in", signed, "--print-certs"))
        check(re.findall(r"certificate SHA-256 digest: ([0-9a-f]{64})", lineage) == [old[0], ours[0]], "its proof leads from the debug key to this key")
        check(libraries(signed) == libraries(debug) != {}, f"both hold the same {len(libraries(debug))} native libraries")
        run(tools() / ("zipalign.exe" if os.name == "nt" else "zipalign"), "-c", "-P", "16", "4", signed, stdout=subprocess.DEVNULL)
        check(True, "it is aligned for 16 KB pages")
        check(BEFORE.is_file() and certificates(BEFORE) == old, f"dist/{BEFORE.name} is there and has the debug key")
        run(gradle, ":app:testDebugUnitTest", "--tests", "*KeyChangeTest*", f"-PkeyChange={BEFORE};{signed}", "--rerun", "--console=plain", "-q", cwd=PROJECT)
        check(True, "Android's package manager accepts it as an update of version 0.3.0, and refuses the way back")
        DIST.mkdir(exist_ok=True)
        kind = "-throwaway-key" if password else ""
        for apk, to in ((signed, f"AvidmuxPort-{version}{kind}.apk"), (debug, f"AvidmuxPort-{version}-debug.apk")):
            shutil.copyfile(apk, DIST / to)
            print(f"dist/{to}: {apk.stat().st_size:,} bytes, SHA-256 {hashlib.sha256((DIST / to).read_bytes()).hexdigest()}")
        # Turns the line numbers of crash reports back into those of the source.
        shutil.copyfile(outputs / "mapping/release/mapping.txt", DIST / f"AvidmuxPort-{version}{kind}-mapping.txt")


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
