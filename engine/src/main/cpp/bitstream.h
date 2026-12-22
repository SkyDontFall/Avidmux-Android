// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "common.h"

/** What a compressed video packet is, read from the bitstream itself, not from container flags. */
struct PictureInfo {
    bool clean = false;       // a decoder can start here and nothing after it refers further back
    bool open = false;        // a decoder can start here, but frames shown before it must be dropped
    bool reference = true;    // other frames may refer to this one
    bool bidirectional = false;  // MPEG-1/2/4 B picture: shown as soon as it is decoded
    bool empty = false;       // produces no picture (MPEG-4 "not coded" placeholder)
};

/** Calls f(pointer, size) for each NAL unit. lengthSize 0 means Annex B start codes. */
void forEachNal(const uint8_t* data, int size, int lengthSize,
                const std::function<void(const uint8_t*, int)>& f);

/** NAL length field size for avcC/hvcC extradata, or 0 for Annex B streams. */
int nalLengthSize(const AVCodecParameters* par);

PictureInfo inspectPicture(const AVCodecParameters* par, int lengthSize, const AVPacket* pkt);
