#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Generates the test clips with desktop FFmpeg (libx264, libx265, libxvid, libvpx, libsvtav1).

Every frame shows its number as text and as a 12-bit barcode along the bottom (white = 1, lowest bit
on the left). Frame n is shown n/25 s after the start, also in the variable-rate clips. The audio
beeps for the first 100 ms of every second, so A/V sync can be measured.

Usage: python make.py [--ffmpeg path] [--font path.ttf] [--jobs n] [name-filter]
       python make.py --check     makes nothing; fails if a clip is missing or older than this script
"""
import argparse
import os
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

p = argparse.ArgumentParser()
p.add_argument("--ffmpeg", default="ffmpeg")
p.add_argument("--font", default="C:/Windows/Fonts/arial.ttf")
p.add_argument("--jobs", type=int, default=6)
p.add_argument("--check", action="store_true")
p.add_argument("filter", nargs="?", default="")
args = p.parse_args()
OUT = Path(__file__).resolve().parent / "out"
for folder in ("black", "pairs", "sounds"):
    (OUT / folder).mkdir(parents=True, exist_ok=True)


def marks(w, h, label="%{frame_num}", first=0):
    font = args.font.replace(":", r"\\:")
    top, bar = h - h // 8, w // 16
    f = [f"drawtext=fontfile={font}:text={label}:fontsize={h // 4}:fontcolor=white:box=1:"
         f"boxcolor=black:x=(w-tw)/2:y=h/4",
         f"drawbox=x=0:y={top}:w=iw:h={h - top}:color=black:t=fill"]
    f += [f"drawbox=x={(k + 2) * bar}:y={top}:w={bar}:h={h - top}:color=white:t=fill:"
          f"enable='mod(floor((n+{first})/{1 << k}),2)'" for k in range(12)]
    return ",".join(f)


def lavfi(graph):
    return ["-f", "lavfi", "-i", graph]


def beep(hz, rate=48000, layout="stereo", seconds=6):
    return lavfi(f"aevalsrc='0.5*sin(2*PI*{hz}*t)*lt(mod(t,1),0.1)':s={rate}:c={layout}:d={seconds}")


VIDEO = lavfi(f"testsrc2=s=640x360:r=25:d=6,{marks(640, 360)}")
AV = VIDEO + beep(1000)
AAC = ["-c:a", "aac", "-b:a", "128k"]
OPUS = ["-c:a", "libopus"]


def x264(bf, *extra, params=""):
    return ["-c:v", "libx264", "-preset", "fast", "-crf", "20", "-pix_fmt", "yuv420p", "-g", "30",
            "-keyint_min", "30", "-sc_threshold", "0", "-bf", str(bf),
            *(["-x264-params", params] if params else []), *extra]


def x265(params, *extra, pix="yuv420p"):
    return ["-c:v", "libx265", "-preset", "fast", "-crf", "22", "-pix_fmt", pix, "-x265-params",
            f"log-level=error:keyint=30:min-keyint=30:scenecut=0:{params}", *extra]


clips = {}
for c in ("mp4", "mov", "mkv", "ts", "avi"):
    clips[f"h264_bf.{c}"] = AV + x264(3) + AAC
    clips[f"h264_nobf.{c}"] = AV + x264(0) + AAC
    tag = {"mp4": ["-tag:v", "hvc1"], "mov": ["-tag:v", "hvc1"], "avi": ["-tag:v", "HEVC"]}.get(c, [])
    clips[f"hevc_nobf.{c}"] = AV + x265("bframes=0", *tag) + AAC
    if c != "avi":
        clips[f"hevc_bf.{c}"] = AV + x265("open-gop=0:bframes=3", *tag) + AAC
        clips[f"hevc_opengop.{c}"] = AV + x265("open-gop=1:bframes=4", *tag) + AAC
for c in ("mp4", "mkv", "ts"):
    clips[f"h264_opengop.{c}"] = AV + x264(3, params="open-gop=1:b-pyramid=none") + AAC
    clips[f"h264_opengop_pyr.{c}"] = AV + x264(3, params="open-gop=1:b-pyramid=normal") + AAC
for c in ("mp4", "mkv"):
    clips[f"vfr.{c}"] = AV + ["-vf", "select='not(eq(mod(n,7),3)+between(n,60,70))'",
                              "-fps_mode", "vfr"] + x264(2) + AAC
    clips[f"two_audio.{c}"] = AV + beep(2000) + ["-map", "0:v", "-map", "1:a", "-map", "2:a"] + \
        x264(2) + ["-c:a:0", "aac", "-c:a:1", "ac3"]
    clips[f"av1.{c}"] = AV + ["-c:v", "libsvtav1", "-preset", "10", "-crf", "35", "-g", "30"] + OPUS
    clips[f"vp9.{c}"] = AV + ["-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "6",
                              "-b:v", "1M", "-g", "30"] + OPUS
    clips[f"hdr10.{c}"] = AV + x265(
        "open-gop=0:bframes=3:colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc:"
        "hdr10=1:max-cll=1000,400", "-color_primaries", "bt2020", "-color_trc", "smpte2084",
        "-colorspace", "bt2020nc", pix="yuv420p10le") + AAC
clips["noaudio.mp4"] = VIDEO + x264(2)
ASP = ["-q:v", "4", "-g", "30", "-bf", "2", "-c:a", "libmp3lame"]
# Noise, because libxvid otherwise skips blocks that did change, which garbles the barcode.
clips["xvid.avi"] = AV + ["-vf", "noise=alls=30:allf=t", "-c:v", "libxvid"] + ASP
clips["divx.avi"] = AV + ["-c:v", "mpeg4", "-vtag", "DIVX"] + ASP
MPEG2 = ["-c:v", "mpeg2video", "-q:v", "4", "-g", "15", "-bf", "2"]
clips["mpeg2_offset.ts"] = AV + MPEG2 + ["-c:a", "mp2", "-output_ts_offset", "1000"]
clips["mpeg2_closed.mkv"] = AV + MPEG2 + ["-flags", "+cgop", "-sc_threshold", "1000000000", "-c:a", "ac3"]
clips["fullrange709.mp4"] = AV + [
    "-vf", "scale=out_range=pc:out_color_matrix=bt709", "-color_range", "pc", "-colorspace",
    "bt709", "-color_primaries", "bt709", "-color_trc", "bt709"] + x264(2) + AAC
# Different size, shape, frame rate and audio format, for inserting into the others.
clips["insert.mp4"] = (lavfi(f"testsrc2=s=480x480:r=30:d=2,hue=h=120,{marks(480, 480, 'i%{frame_num}')}")
                       + beep(3000, 44100, "mono", 2) + x264(2) + AAC)
# Common and awkward sizes: encoders pad their buffers differently for each.
for w, h, extra in ((1280, 720, []), (1920, 1080, []), (1080, 1920, []), (3840, 2160, []), (854, 480, []),
                    (720, 576, ["-aspect", "16:9"])):
    clips[f"size_{w}x{h}.mp4"] = (lavfi(f"testsrc2=s={w}x{h}:r=25:d=2,{marks(w, h)}") + beep(1000, seconds=2)
                                  + x264(2) + AAC + extra)
clips["size_hlg_1920x1080.mp4"] = (
    lavfi(f"testsrc2=s=1920x1080:r=25:d=2,{marks(1920, 1080)}") + beep(1000, seconds=2)
    + x265("open-gop=0:bframes=3:colorprim=bt2020:transfer=arib-std-b67:colormatrix=bt2020nc",
           "-color_primaries", "bt2020", "-color_trc", "arib-std-b67", "-colorspace", "bt2020nc",
           "-tag:v", "hvc1", pix="yuv420p10le") + AAC)
# Frames 40 to 49 and 100 are black. In a folder of their own, as they have no barcode there.
BLACK = AV + ["-vf", "drawbox=color=black:t=fill:enable='between(n,40,49)+eq(n,100)'"]
clips["black/h264.mp4"] = BLACK + x264(3) + AAC
clips["black/hevc10.mkv"] = BLACK + x265("open-gop=1:bframes=4", pix="yuv420p10le") + AAC
clips["black/fullrange.mp4"] = AV + ["-vf", BLACK[-1] + ",scale=out_range=pc", "-color_range", "pc"] + x264(2) + AAC
# For lossless joins. "same" was made with the settings of "first", "sets" needs other parameter sets, and
# each "other" differs in the property it is named after. Frame numbers start at 0 and at 1000.
FIRST = lavfi(f"testsrc2=s=640x360:r=25:d=4,{marks(640, 360)}") + beep(1000, seconds=4)
PAIR = lavfi(f"testsrc2=s=640x360:r=25:d=4,hue=h=90,{marks(640, 360, 'n%{frame_num}', 1000)}") + beep(1000, seconds=4)
HVC1 = ["-tag:v", "hvc1"]
CLOSED = "open-gop=0:bframes=3"
clips["pairs/h264_first.mp4"] = FIRST + x264(3) + AAC
clips["pairs/hevc_first.mp4"] = FIRST + x265(CLOSED, *HVC1) + AAC
for c in ("mp4", "mkv", "ts"):
    tag = HVC1 if c == "mp4" else []
    clips[f"pairs/h264_same.{c}"] = PAIR + x264(3) + AAC
    clips[f"pairs/h264_sets.{c}"] = PAIR + x264(1, params="ref=2:weightp=0:cabac=0") + ["-profile:v", "high"] + AAC
    clips[f"pairs/hevc_same.{c}"] = PAIR + x265(CLOSED, *tag) + AAC
    clips[f"pairs/hevc_sets.{c}"] = PAIR + x265("open-gop=0:bframes=2:ctu=32:ref=2:no-sao=1:no-strong-intra-smoothing=1", *tag) + AAC
clips["pairs/other_size.mp4"] = PAIR + ["-s", "640x352"] + x264(3) + AAC
clips["pairs/other_format.mp4"] = clips["pairs/hevc_same.mp4"]
clips["pairs/other_color.mp4"] = PAIR + x264(3, "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709") + AAC
clips["pairs/other_range.mp4"] = PAIR + ["-vf", "scale=out_range=pc", "-color_range", "pc"] + x264(3) + AAC
clips["pairs/other_depth.mp4"] = PAIR + x264(3, "-pix_fmt", "yuv420p10le") + AAC
clips["pairs/other_profile.mp4"] = PAIR + x264(3, "-profile:v", "main") + AAC
clips["pairs/other_shape.mp4"] = PAIR + x264(3) + ["-aspect", "4:3"] + AAC
clips["pairs/other_rate.mp4"] = PAIR + x264(3) + AAC + ["-ar", "44100"]
clips["pairs/other_layout.mp4"] = PAIR + x264(3) + AAC + ["-ac", "1"]
clips["pairs/other_sound.mp4"] = PAIR + x264(3) + ["-c:a", "ac3"]
clips["pairs/other_number.mp4"] = PAIR + x264(3) + ["-an"]
# Audio files to add to an edit: 8 s that beep at 3000 Hz, unlike the videos.
SOUND = beep(3000, seconds=8)
for name, opts in {
    "beep.mp3": ["-c:a", "libmp3lame", "-b:a", "128k"], "beep.aac": AAC, "beep.m4a": AAC, "beep.flac": ["-c:a", "flac"],
    "beep.wav": ["-c:a", "pcm_s16le"], "beep24.wav": ["-c:a", "pcm_s24le"], "beep.ogg": OPUS, "beep.ac3": ["-c:a", "ac3"],
    "beep.eac3": ["-c:a", "eac3"], "beep.mka": ["-c:a", "aac"], "vorbis.ogg": ["-c:a", "libvorbis"],
}.items():
    clips[f"sounds/{name}"] = SOUND + opts
# Never as loud as a beep, but it changes how many bits a second needs.
NOISE = "0.04*(random(0)-0.5)*lt(mod(t,20),10)"
clips["sounds/vbr.mp3"] = lavfi(f"aevalsrc='0.5*sin(2*PI*3000*t)*lt(mod(t,1),0.1)+{NOISE}':s=44100:c=stereo:d=660") + ["-c:a", "libmp3lame", "-q:a", "6"]
clips["sounds/long.mp4"] = (lavfi(f"testsrc2=s=320x180:r=25:d=640,{marks(320, 180)}") + beep(1000, seconds=640)
                            + ["-c:v", "libx264", "-preset", "ultrafast", "-crf", "35", "-pix_fmt", "yuv420p", "-g", "50"] + AAC)
# A tone of its own on each channel: 400, 600, 800, 60, 1000 and 1200 Hz.
TONES = "|".join(f"0.2*sin(2*PI*{hz}*t)" for hz in (400, 600, 800, 60, 1000, 1200))
SURROUND = lavfi(f"aevalsrc='{TONES}':s=48000:c=5.1:d=4")
clips["sounds/surround.wav"] = SURROUND + ["-c:a", "pcm_s16le"]
clips["sounds/surround.mp4"] = lavfi(f"testsrc2=s=640x360:r=25:d=4,{marks(640, 360)}") + SURROUND + x264(3) + ["-c:a", "aac", "-b:a", "384k"]
clips["sounds/surround.mkv"] = lavfi(f"testsrc2=s=640x360:r=25:d=4,{marks(640, 360)}") + SURROUND + x264(3) + ["-c:a", "ac3", "-b:a", "448k"]
for name, peak in (("quiet", 0.02), ("loud", 0.98)):
    clips[f"sounds/{name}.mp4"] = (lavfi(f"testsrc2=s=640x360:r=25:d=4,{marks(640, 360)}")
                                   + lavfi(f"aevalsrc='{peak}*sin(2*PI*1000*t)*lt(mod(t,1),0.1)':s=48000:c=stereo:d=4")
                                   + x264(3) + ["-c:a", "aac", "-b:a", "256k"])
# Three tracks with languages, the second one the default.
clips["sounds/languages.mkv"] = VIDEO + beep(1000) + beep(2000) + beep(3000) + [
    "-map", "0:v", "-map", "1:a", "-map", "2:a", "-map", "3:a"] + x264(3) + AAC + [
    "-metadata:s:a:0", "language=eng", "-metadata:s:a:1", "language=ger", "-disposition:a:0", "0", "-disposition:a:1", "default",
    "-disposition:a:2", "0"]
# Made from other clips: a rotation flag, and an edit list that hides frames before the start.
derived = {
    "rot90.mp4": ["-display_rotation", "90", "-i", str(OUT / "h264_bf.mp4"), "-c", "copy"],
    "pairs/other_rotation.mp4": ["-display_rotation", "90", "-i", str(OUT / "pairs/h264_same.mp4"), "-c", "copy"],
    "editlist.mp4": ["-ss", "1.48", "-i", str(OUT / "h264_bf.mp4"), "-c", "copy"],
}


if args.check:
    made = Path(__file__).stat().st_mtime
    names = [*clips, *derived]
    bad = [f"missing {n}" for n in names if not (OUT / n).exists()]
    bad += [f"old {n}" for n in names if (OUT / n).exists() and (OUT / n).stat().st_mtime < made]
    # The tests use every file in the folder, also one that this script no longer makes.
    bad += [f"unknown {n}" for f in sorted(OUT.rglob("*")) if f.is_file() and (n := f.relative_to(OUT).as_posix()) not in names]
    print("\n".join([*bad, f"{len(names)} clips, {len(bad)} problems"]))
    sys.exit(1 if bad else 0)


def make(item):
    name, opts = item
    r = subprocess.run([args.ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", *opts,
                        str(OUT / name)], capture_output=True, text=True,
                       env={**os.environ, "SVT_LOG": "1"})
    print(("ok   " if r.returncode == 0 else "FAIL ") + name, r.stderr.strip()[-600:], flush=True)
    return r.returncode == 0


ok = True
for batch in (clips, derived):
    with ThreadPoolExecutor(args.jobs) as pool:
        ok &= all(list(pool.map(make, [i for i in batch.items() if args.filter in i[0]])))
sys.exit(0 if ok else 1)
