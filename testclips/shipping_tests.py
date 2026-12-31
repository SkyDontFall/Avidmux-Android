#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Uses the shipping APK on the phone like a person, through its screen, and checks the exports on this computer, frame by frame.

    python testclips/shipping_tests.py                         tests a copy of the shipping APK
    python testclips/shipping_tests.py dist/ReelSeam-X.apk  the same, and proves that this APK holds the same code

phone_tests.py covers the engine and the app in full, but only as the debug build. This one shows that nothing is missing in the shipping
build, from which R8 removes what it takes for unused code.

The copy has an ID of its own, app.reelseam.check, so that the installed app and its edits are never touched. It is removed at the end,
with every file it made. phone_tests.py uses the same ID, so its copy and the clips in it go too: run push.sh again before the next phone tests. The phone must be unlocked, in English, and nobody may touch it for about 8 minutes.
Some steps open the app's list of all videos on the phone, or Android's list of folders. What else is in there is neither printed nor kept.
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

PACKAGE = "app.reelseam.check"
ACTIVITY = f"{PACKAGE}/app.reelseam.MainActivity"
CLIP = PROJECT / "testclips/out/h264_bf.mp4"  # 150 frames, 25 for each second, a beep at each full second
NAME = "reelseam_check"
VIDEOS = "content://media/external/video/media"
PICTURES = "/sdcard/Pictures/ReelSeamCheck"
FOLDERS = {"Movies/ReelSeam": "video/media", "Music/ReelSeam": "audio/media", "Pictures/ReelSeam": "images/media", "Download/ReelSeam": "downloads",
           "Movies/ReelSeamCheck": "video/media"}


def adb(*args, binary=False):
    run = subprocess.run([os.environ.get("ADB", "adb"), *args], capture_output=True, env={**os.environ, "MSYS_NO_PATHCONV": "1"})
    return run.stdout if binary else (run.stdout + run.stderr).decode("utf-8", "replace").replace("\r\n", "\n").strip()


def shell(command):
    return adb("shell", command)


class Failed(Exception):
    pass


# --- the screen ---

seen = None  # the last reading, until something is pressed. A new one takes 2 seconds.
private = False  # whether the screen can show the user's own videos. Then nothing of it is printed.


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


def on_screen():
    texts = [n[:2] for n in nodes()]
    return f"On the screen: {f'{len(texts)} texts, not printed as they may be private' if private else texts}"


def matching(wanted, again=True):
    return [n for n in (nodes() if again or seen is None else seen) if re.fullmatch(wanted, n[0], re.S)]


def wait(wanted, seconds=20):
    """Waits until a text that matches the pattern is on the screen, and returns it."""
    end = time.time() + seconds
    while True:
        if found := matching(wanted):
            return found[0]
        if time.time() > end:
            raise Failed(f"{wanted!r} did not appear. {on_screen()}")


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
            raise Failed(f"no button {wanted!r} that can be pressed. {on_screen()}")
        touch(f"swipe {width // 2} {height * 85 // 100} {width // 2} {height * 65 // 100} 200")


def go_to(frame):
    press("Go to…")
    press("Time…")
    wait("Go to time.*")
    touch(f"text {frame // 25}.{frame % 25 * 4:02d}")
    press("Go")
    press("Close")
    wait(rf"(Key  |Frame) +{frame} of .*")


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


def export(button, seconds=60, type=None, warned=False, title=None):
    press("Export…")
    if title:
        press("File tags", 20)
        press("Title")
        touch(f"text {title}")
        if "mInputShown=true" in shell("dumpsys input_method"):
            touch("keyevent KEYCODE_BACK")  # the keyboard lies over the buttons
    if type:
        press(type, 20)
    press(button, 20)
    if warned:
        press("Export anyway")
    return saved(seconds)


# --- the steps ---

def videos(name):
    """The numbers of Android's videos with this name, finished or not."""
    return re.findall(r"_id=(\d+)", shell(f"content query --uri '{VIDEOS}?includePending=1' --projection _id --where \"_display_name='{name}'\""))


def add_clip(name):
    """Puts the clip on the phone, as another app would, and returns its address."""
    shell("mkdir -p /sdcard/Movies/ReelSeamCheck")
    adb("push", str(CLIP), f"/sdcard/Movies/ReelSeamCheck/{name}")
    shell(f"am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Movies/ReelSeamCheck/{name}")
    for _ in range(20):
        if found := videos(name):
            return f"{VIDEOS}/{found[0]}"
        time.sleep(0.5)
    raise Failed("Android did not list the clip")


def open_clip():
    uri = add_clip(f"{NAME}.mp4")
    said = shell(f"am start -W -n {ACTIVITY} -a android.intent.action.VIEW -d {uri} -t video/mp4 --grant-read-uri-permission")
    wait(r".*0 of 0–149", 30)
    check("Status: ok" in said, True, "the app starts and opens a video that another app hands over")


def tabs():
    for tab, inside, gone in (("Effects.*", "Turn left", "First frame"), ("Layers", "Main video as layer", "Turn left"), ("Go to…", "First frame", "Main video as layer")):
        press(tab)
        wait(inside)
        check(matching(gone), [], f"the tab {tab!r} shows its panel and no other")
    press("Audio.*")
    wait("More for track 1")
    touch("keyevent KEYCODE_BACK")
    press("Close")
    wait("Set start")


def split(temp):
    go_to(60)
    press("Split")
    wait(r".* 60 of 0–149")
    check([n[1] for n in matching("Split")], [False], "one tap splits, and there is nothing more to split at this frame")
    file = pull(export("Export without re-encoding", title=NAME), temp)
    check(frame_numbers(file), [*range(150)], "a split moves no cut of a lossless export")
    check(json.loads(tool("ffprobe", "-show_entries", "format_tags=title", "-of", "json", file))["format"].get("tags"), {"title": NAME}, "the title is in the file")
    press("Undo")
    check([n[1] for n in matching("Split")], [True], "undo joins the parts again")


def turn(way):
    """0 is upright, 1 is on the side."""
    shell(f"settings put system accelerometer_rotation 0; settings put system user_rotation {way}")
    time.sleep(2)


def handle():
    """Where the middle of the size handle is, when it stands still."""
    before = None
    for _ in range(10):
        now = wait("Size of the picture")[2:]
        if now == before:
            return now
        before = now
    raise Failed("the size handle does not stand still")


def drag(way, to):
    """Takes the handle beside its thin line, near the edge of what a finger can take, and lets it go at this part of the screen."""
    x, y = handle()
    dp = int(re.findall(r"\d+", shell("wm density"))[-1]) / 160
    beside, along = round(14 * dp), round(45 * dp)
    end = round(size()[1] * to)
    touch(f"swipe {x + beside} {y + along} {end} {y + along} 800" if way else f"swipe {x + along} {y + beside} {x + along} {end} 800")
    return handle()[1 - way]


def handles():
    """The size of the picture, upright and on the side, and after a new start."""
    chosen = {}
    for way, name in enumerate(("upright", "on the side")):
        turn(way)
        own = handle()[1 - way]
        small, one, other = drag(way, 0.33), drag(way, 0.6 if way == 0 else 0.42), drag(way, 0.63 if way == 0 else 0.4)
        check((small < one, one == other, other != own), (True, True, True), f"{name}, the handle moves the picture's edge ({own}, {small}, {one}, {other}) and snaps")
        chosen[way] = other
    turn(0)
    stop_and_start()
    wait("Your last edit was not saved|.* of 0–129")
    if matching("Continue", again=False):
        press("Continue")
        wait(r".* of 0–129", 30)
    for way in (0, 1):
        turn(way)
        check(handle()[1 - way], chosen[way], "the size is the same after a new start")
    turn(0)
    drag(0, 0.33)  # room for the controls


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
    lossless = "Move .* and export|Export without re-encoding"
    numbers = frame_numbers(pull(export(lossless), temp))
    check((numbers[0], numbers[-1], numbers == sorted(set(numbers)), set(numbers) >= set(KEPT)), (0, 149, True, True), "lossless export, with the cuts moved")
    place = export(lossless, type=r"Raw H\.264")
    check((str(Path(place).parent), Path(place).suffix), (str(Path("Download/ReelSeam")), ".h264"), "a raw stream is saved among the downloads")
    check(frame_numbers(pull(place, temp)), numbers, "it has the same frames")
    for type, ending in {"MOV": ".mov", "TS": ".ts", "MKV": ".mkv", "MP4": ".mp4"}.items():
        place = export(lossless, type=type)
        check((Path(place).suffix, frame_numbers(pull(place, temp))), (ending, numbers), f"the same as {type}")


def picture(temp):
    go_to(50)
    press("Save frame")
    press("PNG, exact")
    check(frame_numbers(pull(saved(), temp)), [70], "a saved frame")


def sound(temp):
    press("Audio.*")
    press("More for track 1")
    press("Save as audio file…")
    press("Save", 20)  # the sheet closes by itself, so that the message can be seen (bug 29)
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
    wait(r"Saved as .* only for now.*")  # as another app handed the video over
    press("OK")
    wait(rf"{NAME}\.reelseam")
    go_to(10)
    press("Set start")
    press("Delete marked part")
    wait(r".* of 0–9")
    press("Open")
    press("From files.*")
    press(rf"{NAME}\.reelseam", 20)
    press("Replace")  # the app asks, as the last change is not saved
    wait(r".* of 0–129", 30)
    print("  ok: a saved project opens again", flush=True)


def press_folder(name):
    """Presses a folder in Android's list. On some phones, the button at the bottom lies over the last ones that can be seen, and would get the tap."""
    width, height = size()
    for _ in range(30):
        button = matching("(?i)use this folder")
        found = [n for n in matching(re.escape(name), again=False) if not button or n[3] < button[0][3] - height // 20]
        if found:
            return touch(f"tap {found[0][2]} {found[0][3]}")
        touch(f"swipe {width // 2} {height * 70 // 100} {width // 2} {height * 50 // 100} 400")
    raise Failed(f"no folder {name!r} that can be pressed. {on_screen()}")


def to_the_top():
    """Android's list of folders begins with the one that was used last."""
    press("Show roots", 20)
    press(rf"{re.escape(shell('settings get global device_name'))}.*|(?i:.*(internal|phone) storage.*)")


def images(temp):
    """A folder of numbered pictures, chosen in Android's own list of folders, which can show others of the user."""
    global private
    numbers = [1, 2, 3, 9, 10, 12]
    shell(f"mkdir -p {PICTURES}")
    for n in numbers:
        adb("push", str(PROJECT / f"testclips/out/images/png/img_{n:03d}.png"), f"{PICTURES}/{NAME} {n}.png")  # the export gets such a name too, so clean() finds it
    press("Open")
    private = True
    press("Image sequence from a folder…")
    to_the_top()
    for folder in Path(PICTURES).parts[2:]:
        press_folder(folder)
        wait(f"Files in {re.escape(folder)}")
    press("(?i)use this folder")
    press("(?i)allow", 20)
    wait(rf"{NAME} 1-12\.png", 20)
    private = False
    check(bool(matching("6 numbers are missing: 4–8, 11")), True, "a folder of pictures, with its missing numbers")
    press("Open")
    wait(r".*0 of 0–5", 30)
    check(matching(".*(cannot|can only) .*play.*"), [], "no message that it cannot be played")
    check(frame_numbers(pull(export("Re-encode and export", warned=True), temp)), numbers, "the pictures as a video")


def picker():
    """The app's own list of videos, with each kind of access."""
    global private
    private = True
    picked, busy = f"{NAME}_pick.mp4", f"{NAME}_busy.mp4"
    add_clip(picked)
    # What another app is still writing. Its name must be hidden, and the app must leave it alone.
    shell(f"content insert --uri {VIDEOS} --bind _display_name:s:{busy} --bind relative_path:s:Movies/ReelSeamCheck/ --bind is_pending:i:1 --bind mime_type:s:video/mp4")
    check(len(videos(busy)), 1, "another app is writing a video")
    listed = rf".*{re.escape(picked)}.*"

    press("Open")
    press("From this phone's videos")
    press("Don.t allow", 20)
    wait("Android does not let this app see.*")
    width, height = size()
    below = not matching(rf".*{NAME}.*")  # with large text, the explanation fills the screen
    if below:
        touch(f"swipe {width // 2} {height * 70 // 100} {width // 2} {height * 35 // 100} 400")
    check((bool(matching(rf".*{NAME}.*", again=False)), bool(matching(listed, again=False))), (True, False), "without access, the list has only what the app saved")
    if below:
        touch(f"swipe {width // 2} {height * 35 // 100} {width // 2} {height * 70 // 100} 400")

    press("Allow access")
    press("Allow all", 20)
    wait(listed)
    check(matching(rf".*{re.escape(busy)}.*", again=False), [], "with access, it has the videos of others, but none that is still being written")
    press(listed)
    press("Open")
    wait(r".* of 0–149", 30)
    go_to(20)
    press("Set start")
    press("Delete marked part")
    wait(r".* of 0–19")
    stop_and_start()
    wait("Your last edit was not saved|.* of 0–19")
    if matching("Continue", again=False):
        press("Continue")
        wait(r".* of 0–19", 30)
    check(len(videos(busy)), 1, "a video from the list can be opened again later, and the unfinished one of the other app is still there")

    # Taking the access away stops the app.
    touch("keyevent KEYCODE_HOME")
    for permission in ("READ_MEDIA_VIDEO", "READ_MEDIA_VISUAL_USER_SELECTED"):
        shell(f"pm revoke {PACKAGE} android.permission.{permission}")
    shell(f"am start -W -n {ACTIVITY}")
    wait(f"Your last edit was not saved|Locate {re.escape(picked)}")
    if matching("Continue", again=False):
        press("Continue")
    wait(f"Locate {re.escape(picked)}", 30)
    press("Do not open")
    # A tap while the question closes would go to the wrong place.
    for _ in range(20):
        if not matching("Do not open"):
            break
        time.sleep(0.5)
    time.sleep(1)
    print("  ok: without access again, the app asks for the file", flush=True)

    shell(f"pm grant {PACKAGE} android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
    press("Open video or project")
    press("From this phone's videos")
    wait("This app sees only the videos that you chose for it.*")
    check((bool(matching("Allow more videos", again=False)), bool(matching(listed, again=False))), (True, False), "with access to some videos, the user can allow more")
    press("Close")
    private = False


def clean():
    adb("uninstall", PACKAGE)
    for number in videos(f"{NAME}_busy.mp4"):
        shell(f"content delete --uri {VIDEOS}/{number}")
    for folder, kind in FOLDERS.items():
        shell(f"content delete --uri content://media/external/{kind} --where \"_display_name LIKE '{NAME}%'\"")
        shell(f"rm -f /sdcard/{folder}/{NAME}*")
    shell(f"rm -f /sdcard/Download/{NAME}* /sdcard/Documents/{NAME}*; rmdir /sdcard/Movies/ReelSeamCheck")
    shell(f"rm -f {PICTURES}/{NAME}*; rmdir {PICTURES}")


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
        rotation = [(name, shell(f"settings get system {name}")) for name in ("user_rotation", "accelerometer_rotation")]
        try:
            said = adb("install", str(apk))
            check("Success" in said, True, "it can be installed" if "Success" in said else said[-300:])
            shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")  # else Android asks at the first export
            open_clip()
            tabs()
            split(temp)
            edit()
            exports(temp)
            picture(temp)
            sound(temp)
            killed()
            handles()
            project()
            images(temp)
            picker()
        except Failed as e:
            picture_file = Path(tempfile.gettempdir()) / "shipping_test_failed.png"
            if not private:
                picture_file.write_bytes(adb("exec-out", "screencap", "-p", binary=True))
            print(f"FAILED: {e}\nThe screen: {'not kept, as it may be private' if private else picture_file}\nThe log: {shell('logcat -d -t 400 AndroidRuntime:E *:S')[-1500:]}")
            return 1
        finally:
            for name, value in rotation:
                shell(f"settings put system {name} {value}")
            clean()
    print("ALL PASSED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
