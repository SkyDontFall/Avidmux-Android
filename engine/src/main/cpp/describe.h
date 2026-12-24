// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "source.h"

/** As a JSON string, in quotes. Text that is not UTF-8 is taken for Windows-1252, as old programs wrote it. */
std::string quote(const std::string& text);

/** What the app must know about a video, as JSON: format, tracks, tags and chapters. */
std::string describe(const Source& source);

/** The length and tracks of a file with sound, as JSON. */
std::string describeSound(const Media& media);

/** The kind of a subtitle file, how much text it has and how that starts, as JSON. */
std::string describeSubtitles(const TextTrack& track);

/** What only people want to know about a video, as JSON: profile, level, colors and HDR data. Decodes a frame. */
std::string describeDetails(const Source& source);
