#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Uses the shipping APK on the phone like a person, through its screen, and checks the exports on this computer, frame by frame.

    python testclips/shipping_tests.py                         tests a copy of the shipping APK
    python testclips/shipping_tests.py dist/AvidmuxPort-X.apk  the same, and proves that this APK holds the same code

phone_tests.py covers the engine and the app in full, but only as the debug build. This one shows that nothing is missing in the shipping
build, from which R8 removes what it takes for unused code.

The copy has an ID of its own, app.avidmuxport.check, so that the installed app and its edits are never touched. It is removed at the end,
with every file it made. The phone must be unlocked, in English, and nobody may touch it for about 3 minutes.
$ADB can name the adb to use. ffmpeg and ffprobe must be on the PATH.
"""
import functools
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ElementTree
import zipfile
from pathlib import Path

PROJECT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT / "tools"))
import release  # noqa: E402

PACKAGE = "app.avidmuxport.check"
ACTIVITY = f"{PACKAGE}/app.avidmuxport.MainActivity"
CLIP = PROJECT / "testclips/out/h264_bf.mp4"  # 150 frames, 25 for each second, a beep at each full second
NAME = "avidmux_check"
FOLDERS = {"Movies/AvidmuxPort": "video", "Music/AvidmuxPort": "audio", "Pictures/AvidmuxPort": "images", "Movies/AvidmuxCheck": "video"}


def adb(*args, binary=False):
    run = subprocess.run([os.environ.get("ADB", "adb"), *args], capture_output=True, env={**os.environ, "MSYS_NO_PATHCONV": "1"})
    return run.stdout if binary else (run.stdout + run.stderr).decode("utf-8", "replace").replace("\r\n", "\n").strip()


def shell(command):
    return adb("shell", command)


class Failed(Exception):
    pass


# --- the screen ---

seen = None  # the last reading, until something is pressed. A new one takes 2 seconds.


def touch(command):
    global seen
    shell(f"input {command}")
    seen = None


def nodes():
    """What is on the screen: (text, enabled, middle x, middle y) for each text and each description."""
    global seen
    for _ in range(5):
        text = adb("exec-out", "uiautomator dump --compressed /data/local/tmp/check.xml >/dev/null 2>&1; cat /data/local/tmp/check.xml; rm -f /data/local/tmp/check.xml")
        if text.startswith("<?xml"):
            break
        time.sleep(0.5)
    else:
        raise Failed(f"the screen could not be read: {text[-200:]}")
    found = []

    def visit(node, enabled):
        enabled = enabled and node.get("enabled") != "false"
        if bounds := re.findall(r"\d+", node.get("bounds", "")):
            left, top, right, bottom = map(int, bounds)
            for text in {node.get("text"), node.get("content-desc")} - {None, ""}:
                found.append((text, enabled, (left + right) // 2, (top + bottom) // 2))
        for child in node:
            visit(child, enabled)
    visit(ElementTree.fromstring(text), True)
    seen = found
    return found


def matching(wanted, again=True):
    return [n for n in (nodes() if again or seen is None else seen) if re.fullmatch(wanted, n[0], re.S)]


def wait(wanted, seconds=20):
    """Waits until a text that matches the pattern is on the screen, and returns it."""
    end = time.time() + seconds
    while True:
        if found := matching(wanted):
            return found[0]
        if time.time() > end:
            raise Failed(f"{wanted!r} did not appear. On the screen: {[n[0] for n in nodes()]}")


@functools.cache
def size():
    for _ in range(5):
        if found := re.findall(r"(\d+)x(\d+)", shell("wm size")):
            return tuple(map(int, found[-1]))
        time.sleep(1)
    raise Failed("the phone does not say how large its screen is")


def press(wanted, seconds=8):
    """Presses the button with this text or description. Looks for it further down if it is not on the screen."""
    width, height = size()
    end = time.time() + seconds
    again = False
    while True:
        found = [n for n in matching(wanted, again) if n[1]]
        again = True
        if found:
            touch(f"tap {found[0][2]} {found[0][3]}")
            return
        if time.time() > end:
            raise Failed(f"no button {wanted!r} that can be pressed. On the screen: {[n[:2] for n in nodes()]}")
        touch(f"swipe {width // 2} {height * 85 // 100} {width // 2} {height * 65 // 100} 200")


def go_to(frame):
    press("Go to…")
    press("Time…")
    wait("Go to time.*")
    touch(f"text {frame // 25}.{frame % 25 * 4:02d}")
    press("Go")
    press("Close")
    wait(rf"(Key  |Frame) {frame} of .*")


# --- files ---

def pull(path, to):
    local = Path(to) / Path(path).name
    said = adb("pull", f"/sdcard/{path}", str(local))
    if not local.is_file():
        raise Failed(f"{path} is not on the phone: {said}")
    return local


def tool(name, *args):
    run = subprocess.run([name, "-v", "error", *map(str, args)], capture_output=True)
    if run.returncode or run.stderr:
        raise Failed(f"{name}: {run.stderr.decode('utf-8', 'replace')[-500:]}")
    return run.stdout


def frame_numbers(file):
    """The numbers that make.py drew into the frames, 12 bars along the bottom of each."""
    shape = json.loads(tool("ffprobe", "-select_streams", "v:0", "-show_entries", "stream=width,height", "-of", "json", file))["streams"][0]
    width, height = shape["width"], shape["height"]
    row = height - height // 16
    data = tool("ffmpeg", "-i", file, "-map", "0:v:0", "-fps_mode", "passthrough", "-pix_fmt", "gray", "-f", "rawvideo", "-")
    bar = width // 16
    return [sum(1 << k for k in range(12) if data[at + row * width + (k + 2) * bar + bar // 2] > 128) for at in range(0, len(data), width * height)]


def streams(file):
    return [s["codec_name"] for s in json.loads(tool("ffprobe", "-show_entries", "stream=codec_name", "-of", "json", file))["streams"]]


def check(got, wanted, what):
    if got != wanted:
        raise Failed(f"{what}: {str(got)[:300]}, not {str(wanted)[:300]}")
    print(f"  ok: {what}", flush=True)


def saved(seconds=20):
    """Where the file is. The message has to go away by itself, as it would lie over the buttons for the next step."""
    place = wait(r"Saved to .*", seconds)[0].removeprefix("Saved to ").split("\n")[0]
    end = time.time() + 20
    while matching(r"Saved to .*"):
        if time.time() > end:
            raise Failed("the message about the saved file stayed")
    return place


def export(button, seconds=60):
    press("Export…")
    press(button, 20)
    return saved(seconds)


# --- the steps ---

def open_clip():
    shell("mkdir -p /sdcard/Movies/AvidmuxCheck")
    adb("push", str(CLIP), f"/sdcard/Movies/AvidmuxCheck/{NAME}.mp4")
    shell(f"am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Movies/AvidmuxCheck/{NAME}.mp4")
    for _ in range(20):
        if row := re.search(r"_id=(\d+)", shell(f"content query --uri content://media/external/video/media --projection _id --where \"_display_name='{NAME}.mp4'\"")):
            break
        time.sleep(0.5)
    else:
        raise Failed("Android did not list the clip")
    said = shell(f"am start -W -n {ACTIVITY} -a android.intent.action.VIEW -d content://media/external/video/media/{row[1]} -t video/mp4 --grant-read-uri-permission")
    wait(r".*0 of 0–149", 30)
    check("Status: ok" in said, True, "the app starts and opens a video that another app hands over")


def edit():
    go_to(20)
    press("Set start")
    go_to(END)
    press("Set end")
    press("Delete marked part")
    wait(r".* of 0–129")
    press("Undo")
    wait(r".* of 0–149")
    press("Redo")
    wait(r".* of 0–129")
    print("  ok: marking, deleting, undo and redo", flush=True)


KEPT = [*range(0, 20), *range(40, 150)]
END = 40  # the frame at the end marker is not part of the marked part


def exports(temp):
    file = pull(export("Re-encode and export", 120), temp)
    check(frame_numbers(file), KEPT, f"frame-exact export, {streams(file)}")
    # The cuts are not at clean places, so the lossless export moves them. Its first frame and its end stay.
    numbers = frame_numbers(pull(export("Move .* and export|Export without re-encoding"), temp))
    check((numbers[0], numbers[-1], numbers == sorted(set(numbers)), set(numbers) >= set(KEPT)), (0, 149, True, True), "lossless export, with the cuts moved")


def picture(temp):
    go_to(50)
    press("Save frame")
    press("PNG, exact")
    check(frame_numbers(pull(saved(), temp)), [70], "a saved frame")


def sound(temp):
    press("Audio.*")
    press("More for track 1")
    press("Save as audio file…")
    press("Save", 20)
    touch("keyevent KEYCODE_BACK")
    check(streams(pull(saved(60), temp)), ["aac"], "only the sound")


def stop_and_start():
    """As Android does it with apps in the background. "force-stop" would also take away the right to read a video that was handed over."""
    before = shell(f"pidof {PACKAGE}")
    touch("keyevent KEYCODE_HOME")
    end = time.time() + 20
    while shell(f"pidof {PACKAGE}"):
        if time.time() > end:
            raise Failed(f"Android did not stop the app, process {before}")
        time.sleep(0.5)
        shell(f"am kill {PACKAGE}")
    shell(f"am start -W -n {ACTIVITY}")


def killed():
    stop_and_start()
    wait("Your last edit was not saved|.* of 0–129")
    if matching("Continue", again=False):
        press("Continue")
        wait(r".* of 0–129", 30)
    print("  ok: the edit is back after the app was stopped", flush=True)


def project():
    press("Save project")
    press("SAVE|Save", 20)
    wait(rf"{NAME}\.avidmux")
    go_to(10)
    press("Set start")
    press("Delete marked part")
    wait(r".* of 0–9")
    press("Open")
    press("From files.*")
    press(rf"{NAME}\.avidmux", 20)
    press("Replace")  # the app asks, as the last change is not saved
    wait(r".* of 0–129", 30)
    print("  ok: a saved project opens again", flush=True)


def clean():
    adb("uninstall", PACKAGE)
    for folder, kind in FOLDERS.items():
        shell(f"content delete --uri content://media/external/{kind}/media --where \"_display_name LIKE '{NAME}%'\"")
        shell(f"rm -f /sdcard/{folder}/{NAME}*")
    shell(f"rm -f /sdcard/Download/{NAME}* /sdcard/Documents/{NAME}*; rmdir /sdcard/Movies/AvidmuxCheck")


def code_of(apk):
    """Each file with code in an APK. The signature, the manifest and the resources hold the ID, so they differ."""
    with zipfile.ZipFile(apk) as z:
        return {n: hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist() if n.endswith((".dex", ".so"))}


def build(temp):
    gradle = PROJECT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    release.run(gradle, ":app:assembleRelease", "-PcheckId", "--console=plain", "-q", cwd=PROJECT)
    apk = Path(temp) / "check.apk"
    release.run(*release.apksigner("sign", *release.DEBUG_KEY_OPTIONS, "--v4-signing-enabled", "false", "--out", apk,
                                   PROJECT / "app/build/outputs/apk/release/app-release-unsigned.apk"))
    name, _, version, debuggable = release.describe(apk)
    check((name, debuggable), (PACKAGE, False), f"a copy of the shipping APK, version {version}")
    return apk


def main():
    if len(sys.argv) > 2 or sys.argv[1:] and not Path(sys.argv[1]).is_file():
        sys.exit(__doc__)
    if adb("get-state") != "device":
        sys.exit("No phone, or more than one. See: adb devices")
    if f"package:{PACKAGE}" in shell("pm list packages").splitlines():
        clean()  # left behind by a run that was killed
    with tempfile.TemporaryDirectory() as temp:
        apk = build(temp)
        if sys.argv[1:]:
            check(code_of(sys.argv[1]), code_of(apk), f"{Path(sys.argv[1]).name} holds the same code, byte for byte")
        try:
            said = adb("install", str(apk))
            check("Success" in said, True, "it can be installed" if "Success" in said else said[-300:])
            shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")  # else Android asks at the first export
            open_clip()
            edit()
            exports(temp)
            picture(temp)
            sound(temp)
            killed()
            project()
        except Failed as e:
            picture_file = Path(tempfile.gettempdir()) / "shipping_test_failed.png"
            picture_file.write_bytes(adb("exec-out", "screencap", "-p", binary=True))
            print(f"FAILED: {e}\nThe screen: {picture_file}\nThe log: {shell('logcat -d -t 400 AndroidRuntime:E *:S')[-1500:]}")
            return 1
        finally:
            clean()
    print("ALL PASSED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
