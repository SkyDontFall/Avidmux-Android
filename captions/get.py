#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Gets the speech engine and its models from their official sources into captions/out, which is not in Git, and checks their hashes.

    python captions/get.py
"""
import hashlib
import io
import shutil
import sys
import tarfile
import urllib.request
from pathlib import Path

OUT = Path(__file__).resolve().parent / "out"
ENGINE = "whisper.cpp-1.9.6"
FILES = {
    # MIT license.
    "engine.tar.gz": ("https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.9.6.tar.gz",
                      "7ab15dc88022d2425ad94dcffd8abbf1b6d7018089b4e48d6b40780738e0b445"),
    # OpenAI's Whisper base in all its languages, with weights of 5 bits. MIT license.
    "models/speech.bin": ("https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base-q5_1.bin",
                          "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"),
    # Silero VAD 6.2, which finds where someone speaks. MIT license.
    "models/voice.bin": ("https://huggingface.co/ggml-org/whisper-vad/resolve/9ffd54a1e1ee413ddf265af9913beaf518d1639b/ggml-silero-v6.2.0.bin",
                         "2aa269b785eeb53a82983a20501ddf7c1d9c48e33ab63a41391ac6c9f7fb6987"),
}


def main():
    fresh = False
    for name, (address, sha256) in FILES.items():
        to = OUT / name
        if to.is_file() and hashlib.sha256(to.read_bytes()).hexdigest() == sha256:
            print(f"{name}: here already")
            continue
        print(f"{name}: from {address}", flush=True)
        with urllib.request.urlopen(address) as r:
            data = r.read()
        if (found := hashlib.sha256(data).hexdigest()) != sha256:
            sys.exit(f"{name} is not the expected file. Its SHA-256 is {found}, not {sha256}. Nothing was kept.")
        to.parent.mkdir(parents=True, exist_ok=True)
        to.write_bytes(data)
        fresh |= name == "engine.tar.gz"
    done = OUT / ENGINE / "complete"
    if done.exists() and not fresh:
        return print(f"Ready: {OUT}")
    shutil.rmtree(OUT / ENGINE, ignore_errors=True)
    # Without its examples and bindings for other languages, whose long paths Windows may refuse. The recording is for the tests.
    wanted = tuple(f"{ENGINE}/{part}" for part in ("CMakeLists.txt", "LICENSE", "cmake/", "include/", "src/", "ggml/", "samples/jfk.wav"))
    with tarfile.open(fileobj=io.BytesIO((OUT / "engine.tar.gz").read_bytes())) as tar:
        tar.extractall(OUT, [m for m in tar.getmembers() if m.name.startswith(wanted)], filter="data")
    done.touch()
    print(f"Ready: {OUT}")


if __name__ == "__main__":
    main()
