// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "common.h"

/**
 * Encodes a decoded frame as PNG at its own size: 8 bits per channel for 8-bit video, 16 for more.
 * Applies the rotation, keeps transfer values as they are and records color information.
 */
PacketPtr encodePng(const AVFrame* frame, int rotation, AVRational pixelAspect);
