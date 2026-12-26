// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "common.h"

/** What a compressed video packet is, read from the bitstream itself, not from container flags. */
struct PictureInfo {
    bool clean = false;       // a decoder can start here and nothing after it refers further back
    bool open = false;        // a decoder can start here, but frames shown before it must be dropped
    bool reference = true;    // other frames may refer to this one
    bool bidirectional = false;  // B picture of MPEG-1/2/4 and VC-1: shown as soon as it is decoded
    bool empty = false;       // produces no picture (MPEG-4 "not coded" placeholder)
};

/** Calls f(pointer, size) for each NAL unit. lengthSize 0 means Annex B start codes. */
void forEachNal(const uint8_t* data, int size, int lengthSize,
                const std::function<void(const uint8_t*, int)>& f);

/**
 * Calls f(type, start, header size, end) for each unit of an AV1 packet, until it returns false or the packet makes no sense.
 */
void forEachObu(const uint8_t* data, int size, const std::function<bool(int, const uint8_t*, int, const uint8_t*)>& f);

/** NAL length field size for avcC/hvcC extradata, or 0 for Annex B streams. */
int nalLengthSize(const AVCodecParameters* par);

/** The SPS and PPS (and VPS for HEVC) stored with the codec parameters, each without framing. */
std::vector<std::string> parameterSets(const AVCodecParameters* par);

/** Whether an H.264 or HEVC NAL unit is an SPS, PPS or VPS. */
bool isParameterSet(AVCodecID codec, const uint8_t* nal);

/** Whether it is an SPS. */
bool isSequenceSet(AVCodecID codec, const uint8_t* nal);

/**
 * Frames a packet's NAL units anew, from one length field size to another (0 means start codes), and puts
 * these parameter sets in front of the picture unless the packet brings an SPS of its own. The NAL units already
 * there stay as they are.
 */
void rewriteNals(AVCodecID codec, AVPacket* pkt, int fromLength, int toLength, const std::vector<std::string>& sets);

PictureInfo inspectPicture(const AVCodecParameters* par, int lengthSize, const AVPacket* pkt);
