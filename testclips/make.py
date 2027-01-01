#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Generates the test clips with desktop FFmpeg (libx264, libx265, libxvid, libvpx, libsvtav1).

Every frame shows its number as text and as a 12-bit barcode along the bottom (white = 1, lowest bit
on the left). Frame n is shown n/25 s after the start, also in the variable-rate clips. The audio
beeps for the first 100 ms of every second, so A/V sync can be measured.

The clips in "samples" are different: no free program writes these formats, so they come from FFmpeg's public
test files (https://fate-suite.ffmpeg.org). They are not part of this project.

Usage: python make.py [--ffmpeg path] [--font path.ttf] [--jobs n] [name-filter]
       python make.py --check     makes nothing; fails if a clip is missing or older than this script
       python make.py --selfcheck makes nothing; reads the golden clips back and compares them with what was asked
"""
import argparse
import hashlib
import os
import struct
import subprocess
import sys
import tempfile
import urllib.request
import zlib
from array import array
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

p = argparse.ArgumentParser()
p.add_argument("--ffmpeg", default="ffmpeg")
p.add_argument("--font", default="C:/Windows/Fonts/arial.ttf")
p.add_argument("--jobs", type=int, default=6)
p.add_argument("--check", action="store_true")
p.add_argument("--selfcheck", action="store_true")
p.add_argument("filter", nargs="?", default="")
args = p.parse_args()
OUT = Path(__file__).resolve().parent / "out"
for folder in ("black", "damaged", "encoders", "golden", "images", "pairs", "refused", "samples", "sounds", "texts"):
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


def claps(at, seconds):
    """Tones that come ever faster, so that only one place fits. Starts at second [at] of the event."""
    t = f"(t+{at})"
    return lavfi(f"aevalsrc='0.5*sin(2*PI*700*t)*gte({t},0)*lt(mod({t}*{t}*0.17,1),0.4)':s=48000:c=mono:d={seconds}")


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
# Like a camera that moves: a new picture each time, with much detail and some noise. Encoders have to work for it.
clips["encoders/moving.mp4"] = (lavfi(f"mandelbrot=s=1920x1080:rate=30:start_scale=2:end_scale=0.02:end_pts=360,trim=duration=12,noise=alls=5:allf=t,{marks(1920, 1080)}")
                                + beep(1000, seconds=12) + x264(2) + AAC)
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
# The other containers that are opened, each with what is usual in it, and pairs of container and codec that no clip above has.
TEN = "yuv420p10le"
DNX = ["-c:v", "dnxhd", "-profile:v", "dnxhr_hq", "-pix_fmt", "yuv422p"]
PRORES = ["-c:v", "prores_ks", "-profile:v", "2", "-pix_fmt", "yuv422p10le"]
MJPEG = ["-c:v", "mjpeg", "-q:v", "3", "-pix_fmt", "yuvj422p", "-color_range", "pc"]
VP8 = ["-c:v", "libvpx", "-deadline", "realtime", "-cpu-used", "6", "-b:v", "1M", "-g", "30"]
VP9_10 = ["-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "6", "-b:v", "1M", "-g", "30", "-pix_fmt", TEN]
AV1 = ["-c:v", "libsvtav1", "-preset", "10", "-crf", "35", "-g", "30"]
AV1_10 = AV1 + ["-pix_fmt", TEN]
MPEG1 = ["-c:v", "mpeg1video", "-q:v", "4", "-g", "15", "-bf", "2"]
MPEG4 = ["-c:v", "mpeg4", "-q:v", "4", "-g", "30", "-bf", "2"]
OLD = ["-q:v", "4", "-g", "30"]  # the codecs that have no B-frames
MP2, MP3, AC3 = (["-c:a", c, "-b:a", "192k"] for c in ("mp2", "libmp3lame", "ac3"))
PCM = ["-c:a", "pcm_s16le"]
X265_10 = x265("open-gop=0:bframes=3", pix=TEN)
clips |= {
    "h264_bf.flv": AV + x264(3) + AAC, "h264_nobf.flv": AV + x264(0) + MP3, "hevc.flv": AV + x265("open-gop=0:bframes=3") + AAC,
    "hevc10.flv": AV + X265_10 + OPUS, "vp9.flv": clips["vp9.mp4"], "vp9_10.flv": AV + VP9_10 + ["-c:a", "flac"], "av1.flv": AV + AV1 + AAC,
    "av1_10.flv": AV + AV1_10 + AAC, "sorenson.flv": AV + ["-c:v", "flv", *OLD, "-ar", "44100"] + MP3,
    "sorenson_pcm.flv": AV + ["-c:v", "flv", *OLD, "-ar", "44100"] + PCM,
    "sorenson_adpcm.flv": AV + ["-c:v", "flv", *OLD, "-ar", "44100", "-c:a", "adpcm_swf"],
    "sorenson_speex.flv": AV + ["-c:v", "flv", *OLD, "-ar", "16000", "-ac", "1", "-c:a", "libspeex"],
    "sorenson_nelly.flv": AV + ["-c:v", "flv", *OLD, "-ar", "44100", "-ac", "1", "-c:a", "nellymoser"],
    "wmv1.wmv": AV + ["-c:v", "wmv1", *OLD, "-c:a", "wmav1", "-b:a", "128k"], "wmv2.wmv": AV + ["-c:v", "wmv2", *OLD, "-c:a", "wmav2", "-b:a", "128k"],
    "msmpeg4v2.asf": AV + ["-c:v", "msmpeg4v2", *OLD] + MP3, "msmpeg4v3.asf": AV + ["-c:v", "msmpeg4", *OLD] + PCM, "mpeg4.asf": AV + MPEG4 + AAC,
    "mpeg2.mpg": AV + MPEG2 + MP2 + ["-f", "vob"], "mpeg2_ac3.vob": AV + MPEG2 + AC3, "mpeg1.mpg": AV + MPEG1 + MP2 + ["-f", "mpeg"],
    "mpeg1_mp3.mpg": AV + MPEG1 + MP3 + ["-f", "mpeg"], "h264.mpg": AV + x264(3) + MP2 + ["-f", "vob"], "mpeg2_pcm.vob": AV + MPEG2 + ["-c:a", "pcm_dvd"],
    "mpeg2_dts.vob": AV + MPEG2 + ["-c:a", "dca", "-strict", "-2", "-b:a", "768k"],
    "mpeg2.mxf": AV + MPEG2 + PCM, "h264.mxf": AV + x264(3) + PCM, "h264_10.mxf": AV + x264(0, "-pix_fmt", TEN) + ["-c:a", "pcm_s24le"],
    "dnxhr.mxf": AV + DNX + PCM, "prores.mxf": AV + PRORES + PCM,
    "h264_10.mp4": AV + x264(3, "-pix_fmt", TEN) + ["-c:a", "eac3"], "h264_10.mov": AV + x264(3, "-pix_fmt", TEN) + PCM,
    "h264_10.mkv": AV + x264(3, "-pix_fmt", TEN) + ["-c:a", "eac3"], "h264_10.ts": AV + x264(3, "-pix_fmt", TEN) + ["-c:a", "eac3"],
    "hevc10.mov": AV + X265_10 + ["-tag:v", "hvc1", "-c:a", "pcm_s24le"], "hevc10.ts": AV + X265_10 + AC3,
    "mpeg1.mp4": AV + MPEG1 + MP3, "mpeg1.mkv": AV + MPEG1 + MP2, "mpeg1.ts": AV + MPEG1 + MP3, "mpeg1.avi": AV + MPEG1 + MP2,
    "mpeg2.mp4": AV + MPEG2 + MP2, "mpeg2.mov": AV + MPEG2 + PCM, "mpeg2.avi": AV + MPEG2 + AC3, "mpeg2_opus.ts": AV + MPEG2 + OPUS,
    "mpeg2_dts.ts": AV + MPEG2 + ["-c:a", "dca", "-strict", "-2", "-b:a", "768k"], "mpeg2_bluray.m2ts": AV + MPEG2 + ["-c:a", "pcm_bluray"],
    "mpeg4.mp4": AV + MPEG4 + ["-c:a", "dca", "-strict", "-2", "-b:a", "768k"], "mpeg4.mov": AV + MPEG4 + ["-c:a", "alac"], "mpeg4.mkv": AV + MPEG4 + ["-c:a", "libvorbis"],
    "msmpeg4v3.avi": AV + ["-c:v", "msmpeg4", "-vtag", "DIV3", *OLD] + PCM, "msmpeg4v2.avi": AV + ["-c:v", "msmpeg4v2", *OLD] + MP3,
    "msmpeg4v3.mkv": AV + ["-c:v", "msmpeg4", *OLD, "-c:a", "flac"], "wmv2.mkv": AV + ["-c:v", "wmv2", *OLD] + PCM,
    "vp8.mkv": AV + VP8 + ["-c:a", "libvorbis"], "vp9_10.mp4": AV + VP9_10 + ["-c:a", "flac"], "vp9_10.mkv": AV + VP9_10 + OPUS,
    "av1_10.mp4": AV + AV1_10 + OPUS, "av1_10.mkv": AV + AV1_10 + ["-c:a", "truehd", "-strict", "-2"],
    "mjpeg.mov": AV + MJPEG + PCM, "mjpeg.mkv": AV + MJPEG + ["-c:a", "dca", "-strict", "-2", "-b:a", "768k"], "mjpeg.avi": AV + MJPEG + PCM,
    "prores.mov": AV + PRORES + PCM, "prores.mkv": AV + PRORES + MP3, "dnxhr.mov": AV + DNX + PCM, "dnxhr.mkv": AV + DNX + ["-c:a", "flac"],
}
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
# The app's FFmpeg has no decoder for this.
clips["refused/ffv1.mkv"] = VIDEO + ["-c:v", "ffv1", "-t", "1"]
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
# Digital silence, which makes the smallest FLAC frames there are.
clips["sounds/silence.flac"] = lavfi("aevalsrc=0:s=48000:c=mono:d=8") + ["-c:a", "flac", "-sample_fmt", "s16"]
# Never as loud as a beep, but it changes how many bits a second needs.
NOISE = "0.04*(random(0)-0.5)*lt(mod(t,20),10)"
clips["sounds/vbr.mp3"] = lavfi(f"aevalsrc='0.5*sin(2*PI*3000*t)*lt(mod(t,1),0.1)+{NOISE}':s=44100:c=stereo:d=660") + ["-c:a", "libmp3lame", "-q:a", "6"]
clips["sounds/long.mp4"] = (lavfi(f"testsrc2=s=320x180:r=25:d=640,{marks(320, 180)}") + beep(1000, seconds=640)
                            + ["-c:v", "libx264", "-preset", "ultrafast", "-crf", "35", "-pix_fmt", "yuv420p", "-g", "50"] + AAC)
# The sound ends long before the picture.
for c, codec in (("mp4", AAC), ("mkv", ["-c:a", "libmp3lame", "-b:a", "128k"])):
    clips[f"sounds/short.{c}"] = (lavfi(f"testsrc2=s=320x180:r=25:d=30,{marks(320, 180)}") + beep(1000, seconds=10)
                                  + ["-c:v", "libx264", "-preset", "ultrafast", "-crf", "35", "-pix_fmt", "yuv420p", "-g", "50"] + codec)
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
# What files say about themselves, with subtitles and chapters. Every word that a test must not find in a new file has "Secret" in it.
CUES = [(k + 0.2, k + 0.8, f"Cue {k}") for k in range(6)]
CUES.insert(3, (2.5, 3.6, "Long \u00fc \U0001f3ac"))


def srt(cues):
    def time(t):
        return f"00:00:{int(t):02},{round(t % 1 * 1000):03}"
    return "\n".join(f"{i}\n{time(a)} --> {time(b)}\n<i>{text}</i>\nsecond line\n" for i, (a, b, text) in enumerate(cues, 1))


STYLED = """[Script Info]
ScriptType: v4.00+
PlayResX: 640
PlayResY: 360

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Default,Arial,28,&H00FFFFFF,&H000000FF,&H00000000,&H64000000,0,0,0,0,100,100,0,0,1,2,1,2,10,10,10,1
Style: Sign,Arial,40,&H0000FFFF,&H000000FF,&H00000000,&H64000000,-1,0,0,0,100,100,0,0,1,2,1,8,10,10,10,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
""" + "\n".join(f"Dialogue: 0,0:00:{a:05.2f},0:00:{b:05.2f},Sign,,0,0,0,,{{\\pos(320,60)}}{text}\\Nsecond line" for a, b, text in CUES) + "\n"
CAFE = srt([(0.5, 1.5, "Caf\u00e9 \u201eZ\u00fcrich\u201c \u20ac")])
FACTS = ";FFMETADATA1\ntitle=Secret title\nartist=Secret person\ncomment=Secret comment\ncreation_time=2021-02-03T04:05:06Z\nlocation=+12.9716+077.5946/\n" + \
    "".join(f"[CHAPTER]\nTIMEBASE=1/1000\nSTART={a}\nEND={b}\ntitle={t}\n" for a, b, t in ((0, 2000, "Beginning"), (2000, 4400, "Middle \u00fc"), (4400, 6000, "End")))
texts = {
    "texts/cues.srt": srt(CUES).encode(), "texts/styled.ass": STYLED.encode(), "texts/windows.srt": CAFE.encode("cp1252"),
    "texts/utf16.srt": b"\xff\xfe" + CAFE.replace("\n", "\r\n").encode("utf-16-le"), "texts/facts.txt": FACTS.encode(),
}
SPOKEN = AV + ["-i", str(OUT / "texts/cues.srt"), "-i", str(OUT / "texts/styled.ass"), "-i", str(OUT / "texts/facts.txt"), "-map_metadata", "4", "-map_chapters", "4",
               "-map", "0:v", "-map", "1:a", *x264(2), *AAC, "-metadata:s:a", "title=Secret track"]
clips["described.mp4"] = SPOKEN + ["-map", "2:s", "-c:s", "mov_text", "-metadata:s:s", "language=ger", "-metadata:s:v", "handler_name=Secret maker"]
clips["described.mov"] = SPOKEN + ["-timecode", "01:00:00:00", "-metadata", "make=Secret make", "-metadata", "model=Secret model"]
clips["described.mkv"] = SPOKEN + [
    "-map", "2:s", "-map", "3:s", "-c:s:0", "srt", "-c:s:1", "ass", "-metadata:s:s:0", "language=ger", "-metadata:s:s:1", "language=eng", "-metadata:s:s:1", "title=Secret signs",
    "-metadata:s:v", "creation_time=2021-02-03T04:05:06Z", "-metadata", "GPSLatitude=12.97 Secret", "-attach", str(OUT / "texts/facts.txt"), "-metadata:s:t", "mimetype=text/plain",
    "-metadata:s:t", "filename=Secret.txt"]
# Made from other clips: a rotation flag, an edit list that hides frames before the start, and a video without a keyframe.
derived = {
    "rot90.mp4": ["-display_rotation", "90", "-i", str(OUT / "h264_bf.mp4"), "-c", "copy"],
    "pairs/other_rotation.mp4": ["-display_rotation", "90", "-i", str(OUT / "pairs/h264_same.mp4"), "-c", "copy"],
    "editlist.mp4": ["-ss", "1.48", "-i", str(OUT / "h264_bf.mp4"), "-c", "copy"],
    "damaged/no_keyframe.mkv": ["-i", str(OUT / "h264_bf.mp4"), "-an", "-c", "copy", "-bsf:v", "noise=drop=key"],
}
# Where the file is, its SHA-256, options for reading it, and more for writing. Only the container is changed, by a copy.
WMAPRO = ("isom/vc1-wmapro.ism", "2e3b095a96514b1ea5d8df91120e72040423b05d59ebe945b90a4e043bbd93b9", [])
RAW = ("vc1/SMM0005.rcv", "2de6e6efe960bb0d93b0bfc0229e0b3b1fcdca72eb4b3e290de5f24fafa456f9", ["-r", "25"])
FIELDS = ("vc1/SA10143.vc1", "5d4a5dff66ca45f32331810fc7f845ab0600850a0ee97d05db32572bb588222e", ["-r", "25"])
samples = {
    "samples/vp6.flv": ("flash-vp6/clip1024.flv", "f61d4a1696000cbb6d1e6a8bd7e4682656da3ad017c49fd6d7c47a7f28d8aefe", []),
    "samples/vp6_alpha.flv": ("flash-vp6/300x180-Scr-f8-056alpha.flv", "7f4925da2a8fec9822c823ccf16794cc1a0aa7779c7d2f0d83e62ef0a8e054cb", []),
    "samples/vc1_wmapro.wmv": WMAPRO, "samples/vc1_wmapro.mkv": WMAPRO, "samples/wmv3.wmv": RAW, "samples/wmv3.mkv": RAW,
    "samples/vc1_fields.mkv": FIELDS,
    "picture_subtitles.mkv": ("sub/pgs_sub.sup", "ce6d8ed89cf557e34b90d49c5ce955731935c485b93892f69ab276cfe0c36c27", ["-i", str(OUT / "h264_bf.mp4")],
                              ["-map", "0", "-map", "1", "-t", "6"]),
}
# Image sequences of 30 pictures each, 0 to 29, one kind in a folder.
NUMBERS = lavfi(f"testsrc2=s=640x360:r=25:d=1.2,{marks(640, 360)}")
series = {
    "png": (["-pix_fmt", "rgb24"], "png"), "png16": (["-pix_fmt", "rgb48be"], "png"), "png_alpha": (["-pix_fmt", "rgba"], "png"),
    "jpeg": (["-pix_fmt", "yuvj420p", "-q:v", "2"], "jpg"), "jpeg444": (["-pix_fmt", "yuvj444p", "-q:v", "2"], "jpg"),
    "webp": (["-c:v", "libwebp", "-quality", "95"], "webp"), "webp_lossless": (["-c:v", "libwebp", "-lossless", "1", "-pix_fmt", "bgra"], "webp"),
    "bmp": (["-pix_fmt", "bgr24"], "bmp"), "tiff": (["-pix_fmt", "rgb24", "-compression_algo", "lzw"], "tiff"),
}
# Pictures that are not alike, see images_test.cpp.
QUARTERS = "color=red:s={s},drawbox=x=iw/2:w=iw/2:h=ih/2:color=lime:t=fill,drawbox=y=ih/2:w=iw/2:h=ih/2:color=blue:t=fill,drawbox=x=iw/2:y=ih/2:w=iw/2:h=ih/2:color=white:t=fill"
SMALL = QUARTERS.format(s="160x120") + ",format=gbrp"
STORED = {1: "null", 2: "hflip", 3: "hflip,vflip", 4: "vflip", 5: "transpose=0", 6: "transpose=2", 7: "transpose=3", 8: "transpose=1"}
mixed = [(SMALL, 0), (QUARTERS.format(s="320x240"), 0), ("color=yellow:s=100x100", 0), (SMALL + ",format=gbrap,geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='255*gte(X,W/2)'", 0)]
mixed += [(f"{SMALL},{turn}", direction) for direction, turn in STORED.items()]
pictures = [f"images/{n}/img_{i:03}.{ext}" for n, (_, ext) in series.items() for i in range(30)]
pictures += [f"images/mixed_{ext}/img_{i:03}.{ext}" for ext in ("png", "jpg") for i in range(len(mixed))]
# Golden clips: the answers are known, so --selfcheck reads them back. Beeps are 1 kHz at whole seconds,
# except in camera B: its beeps come SHIFT s late and its clock runs DRIFT fast. The green screen has a red box.
W, H, CAM, SHIFT, DRIFT = 640, 360, 20, 0.75, 0.003
GREEN = f"color=c=0x00b140:s={W}x{H}:r=25:d=4,drawbox=x=40:y=210:w=120:h=90:color=red:t=fill,{marks(W, H)}"
KEYED = GREEN + ",format=rgba,colorkey=0x00b140:0.2:0.1"
clips |= {
    "golden/bars.mp4": lavfi(f"smptebars=s={W}x{H}:r=25:d=4,{marks(W, H)}") + beep(1000, seconds=4) + x264(2) + AAC,
    "golden/cam_a.mp4": lavfi(f"testsrc2=s={W}x{H}:r=25:d={CAM},{marks(W, H)}") + beep(1000, seconds=CAM) + x264(2) + AAC,
    "golden/cam_b.mp4": lavfi(f"testsrc2=s={W}x{H}:r=25:d={CAM},{marks(W, H)}") + lavfi(
        f"aevalsrc='0.5*sin(2*PI*1000*t)*gte(t,{SHIFT})*lt(mod((t-{SHIFT})/(1+{DRIFT}),1),0.1)':s=48000:c=stereo:d={CAM}")
    + x264(2) + AAC,
    "golden/green.mp4": lavfi(GREEN) + x264(2),
    # One event with sound that never repeats, for lining up: the second video starts 2 s later, the recorder 1.5 s earlier.
    "golden/claps.mp4": lavfi(f"testsrc2=s={W}x{H}:r=25:d=20") + claps(0, 20) + x264(2) + AAC,
    "golden/claps_late.mp4": lavfi(f"testsrc2=s={W}x{H}:r=25:d=12") + claps(2, 12) + x264(2) + AAC,
    "golden/claps_early.wav": claps(-1.5, 20) + ["-c:a", "pcm_s16le"],
    # The GIF encoder drops alpha, so the palette keeps one entry for transparency. No dither: it would blur the barcode.
    "golden/transparent.gif": lavfi(KEYED) + ["-filter_complex", "[0:v]split[a][b];[a]palettegen=reserve_transparent=1[p];"
                                              "[b][p]paletteuse=alpha_threshold=128:dither=none"],
    "golden/transparent.apng": lavfi(KEYED) + ["-c:v", "apng", "-f", "apng"],
}


if args.check:
    made = Path(__file__).stat().st_mtime
    names = [*clips, *derived, *samples, *pictures, *texts]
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


def fetch(item):
    name, (path, digest, opts, *more) = item
    try:
        with urllib.request.urlopen(f"https://fate-suite.ffmpeg.org/{path}", timeout=60) as answer:
            data = answer.read()
    except OSError as e:
        print(f"FAIL {name} not downloaded: {e}")
        return False
    if hashlib.sha256(data).hexdigest() != digest:
        print(f"FAIL {name} is not the file it was")
        return False
    with tempfile.TemporaryDirectory() as folder:
        file = Path(folder) / Path(path).name
        file.write_bytes(data)
        return make((name, [*opts, "-i", str(file), "-c", "copy", *sum(more, [])]))


def with_direction(data, direction):
    """Adds Exif data that says how to turn this PNG or JPEG picture."""
    exif = b"MM\0*" + struct.pack(">IHHHIHHI", 8, 1, 0x0112, 3, 1, direction, 0, 0)
    if data[:4] == b"\x89PNG":
        chunk = b"eXIf" + exif
        return data[:33] + struct.pack(">I", len(exif)) + chunk + struct.pack(">I", zlib.crc32(chunk)) + data[33:]
    return data[:2] + b"\xFF\xE1" + struct.pack(">H", 8 + len(exif)) + b"Exif\0\0" + exif + data[2:]


def draw(item):
    ext, i, (graph, direction) = item
    if ext == "jpg":  # has no transparency, so what would be seen through is black here
        graph += ",format=rgba,premultiply=inplace=1" if "gbrap" in graph else ""
    name = f"images/mixed_{ext}/img_{i:03}.{ext}"
    kind = ["-pix_fmt", "yuvj420p", "-q:v", "2"] if ext == "jpg" else ["-pix_fmt", "rgba" if "gbrap" in graph else "rgb24"]
    done = make((name, lavfi(graph) + ["-frames:v", "1", "-update", "1", *kind]))
    if done and direction:
        (OUT / name).write_bytes(with_direction((OUT / name).read_bytes(), direction))
    return done


def raw(path, *opts):
    """What FFmpeg decodes from a finished clip: the raw bytes of the stream that opts choose."""
    r = subprocess.run([args.ffmpeg, "-hide_banner", "-loglevel", "error", "-i", str(path), *opts, "-"],
                       capture_output=True)
    if r.returncode:
        raise RuntimeError(f"{path.name}: {r.stderr.decode(errors='replace')[-300:]}")
    return r.stdout


def numbers(data, w, h, bpp):
    """The frame number that the barcode of each frame shows (white = 1, lowest bit on the left)."""
    bar, size = w // 16, w * h * bpp
    return [sum((data[f * size + ((h - 10) * w + (k + 2) * bar + bar // 2) * bpp] > 128) << k for k in range(12))
            for f in range(len(data) // size)]


def beeps(path):
    """When each 1 kHz beep starts, in seconds, to 1 ms."""
    samples = array("h", raw(path, "-vn", "-ac", "1", "-ar", "8000", "-f", "s16le"))
    loud = [max(map(abs, samples[i:i + 8])) > 8000 for i in range(0, len(samples) - 7, 8)]
    return [i / 1000 for i, on in enumerate(loud) if on and (i == 0 or not loud[i - 1])]


def fit(xs, ys):
    """The line through the points by least squares: its intercept and slope."""
    mx, my = sum(xs) / len(xs), sum(ys) / len(ys)
    slope = sum((x - mx) * (y - my) for x, y in zip(xs, ys)) / sum((x - mx) ** 2 for x in xs)
    return my - slope * mx, slope


def selfcheck():
    """Reads the golden clips back and compares them with what was asked. Returns the exit code."""
    bad = []
    for name, seconds in (("bars.mp4", 4), ("cam_a.mp4", CAM), ("cam_b.mp4", CAM), ("green.mp4", 4)):
        got = numbers(raw(OUT / "golden" / name, "-f", "rawvideo", "-pix_fmt", "gray"), W, H, 1)
        if got != list(range(seconds * 25)):
            bad.append(f"{name}: frame numbers are not 0 to {seconds * 25 - 1}, in order")
    bars, a, b = (beeps(OUT / "golden" / name) for name in ("bars.mp4", "cam_a.mp4", "cam_b.mp4"))
    if len(bars) != 4 or any(abs(t - k) > 0.01 for k, t in enumerate(bars)):
        bad.append(f"bars.mp4: beeps not at 0 to 3 s, found {bars}")
    if len(a) != CAM or any(abs(t - k) > 0.01 for k, t in enumerate(a)):
        bad.append(f"cam_a.mp4: beeps not at whole seconds, found {len(a)}")
    if len(b) != CAM or any(abs(t - SHIFT - k * (1 + DRIFT)) > 0.01 for k, t in enumerate(b)):
        bad.append(f"cam_b.mp4: beeps not at the shifted, drifted times, found {len(b)}")
    shift, slope = fit(a, b) if len(a) == len(b) else (0, 1)
    if abs(shift - SHIFT) > 0.005:
        bad.append(f"shift is {shift:.4f} s, asked {SHIFT} s")
    if abs(slope - 1 - DRIFT) > 0.0002:
        bad.append(f"drift is {slope - 1:.5f}, asked {DRIFT}")
    for name in ("transparent.gif", "transparent.apng"):
        data = raw(OUT / "golden" / name, "-f", "rawvideo", "-pix_fmt", "rgba")
        size, n = W * H * 4, len(data) // (W * H * 4)
        if numbers(data, W, H, 4) != list(range(n)) or n != 100:
            bad.append(f"{name}: frame numbers are not 0 to 99, in order")
        alpha = lambda f, x, y: data[f * size + (y * W + x) * 4 + 3]
        if any(alpha(f, 5, 5) != 0 or alpha(f, 100, 255) != 255 for f in range(n)):
            bad.append(f"{name}: green is not transparent, or the red box is not solid")
    print("\n".join([*bad, f"golden clips: {len(bad)} problems"]))
    return 1 if bad else 0


if args.selfcheck:
    sys.exit(selfcheck())
ok = True
for name, data in texts.items():
    (OUT / name).write_bytes(data)
for batch in (clips, derived):
    with ThreadPoolExecutor(args.jobs) as pool:
        ok &= all(list(pool.map(make, [i for i in batch.items() if args.filter in i[0]])))
ok &= all([fetch(i) for i in samples.items() if args.filter in i[0]])
if args.filter in "images":
    for folder in (*series, "mixed_png", "mixed_jpg"):
        (OUT / "images" / folder).mkdir(exist_ok=True)
    with ThreadPoolExecutor(args.jobs) as pool:
        ok &= all(list(pool.map(make, [(f"images/{n}/img_%03d.{ext}", NUMBERS + ["-start_number", "0", *opts]) for n, (opts, ext) in series.items()])))
        ok &= all(list(pool.map(draw, [(ext, i, m) for ext in ("png", "jpg") for i, m in enumerate(mixed)])))
sys.exit(0 if ok else 1)
