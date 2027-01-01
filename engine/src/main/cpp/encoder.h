// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <functional>

#include "common.h"
#include "effects.h"

/** What makes the video. The app has the same order. Auto is one of the phone's, chosen by codecOf's caller. */
enum class Encoder { Auto, PhoneH264, PhoneHevc, PhoneAv1, PhoneVp9, X264, X265, SvtAv1, Vpx };

/** How the user wants the picture encoded. */
struct VideoEncoding {
    Encoder encoder = Encoder::Auto;
    /** Bits per second. 0 lets the app choose for the phone's encoders, and the quality decide for the others. */
    int64_t bitrate = 0;
    /** 0 for a small file to 3 for one that looks like the original. */
    int quality = 1;
    /** 0 for a fast export, 1, or 2 for one that takes long and needs fewer bits. */
    int effort = 1;
    /** Looks at the whole video first, so that each part gets the bits it needs. A choice only with x264 and a bitrate. */
    bool twoPasses = false;
    /** At most this many seconds from one keyframe to the next. */
    double keyframes = 2;
    /** The shorter side of the picture, or 0 for that of the source. It never gets larger. */
    int side = 0;
    /** Decodes with the phone's decoder instead of FFmpeg's. */
    bool phoneDecoder = false;
    /** An empty folder for what two passes write down. */
    std::string folder;
    /**
     * The size of the edited picture, upright and with square pixels, or zeros for an edit without effects: then the main
     * video decides about size, turn and shape. side can still make it smaller.
     */
    Size size = {};
    /**
     * Pictures per second of the result, or 0/1 to keep all frames with their times. Frame k then shows what the edit shows at
     * the middle of its time, so frames are repeated or left out, but never mixed. That is what FFmpeg's fps filter does.
     */
    AVRational rate = {0, 1};
    /** Makes a normal video of an HDR one, with 8 bits. Needs a size. */
    bool sdr = false;
    /** For tests: sees each finished frame before it is encoded. */
    std::function<void(const AVFrame*)> watch = {};
};

/** A video as an encoder has to know it. */
struct VideoFormat {
    int width, height;
    AVRational aspect;
    AVRational timeBase;
    double fps;
    /** Bits per second. Not used where the quality decides. */
    int64_t bitrate;
    bool tenBit;
    AVColorRange range = AVCOL_RANGE_UNSPECIFIED;
    AVColorSpace matrix = AVCOL_SPC_UNSPECIFIED;
    AVColorPrimaries primaries = AVCOL_PRI_UNSPECIFIED;
    AVColorTransferCharacteristic curve = AVCOL_TRC_UNSPECIFIED;
    AVChromaLocation chroma = AVCHROMA_LOC_UNSPECIFIED;
    /** Says how bright an HDR video gets, or null. */
    const AVCodecParameters* light = nullptr;
};

AVCodecID codecOf(Encoder encoder);

inline bool isPhones(Encoder e) { return e <= Encoder::PhoneVp9; }

/** Whether it can keep more than 8 bits, if a phone lets it. */
inline bool knowsTenBits(Encoder e) { return codecOf(e) != AV_CODEC_ID_H264; }

/**
 * Whether it looks at the whole video first. With one pass, x265 made a video of 12 seconds 22 % too large, and libvpx
 * 12 % too small, whatever the settings. So they always take two if there is a bitrate to meet.
 */
inline bool takesTwoPasses(Encoder e, const VideoEncoding& how) {
    return how.bitrate && (e == Encoder::X265 || e == Encoder::Vpx || (e == Encoder::X264 && how.twoPasses));
}

/** What users call it, as in "The phone's HEVC encoder". */
std::string nameOf(Encoder encoder);

/** For this long, a failed try of the phone's encoder is not repeated. Another app may only have used it then. */
constexpr int FAILURE_SECONDS = 5;

/** Whether this encoder takes video of this size. Tries out the phone's, so the first time takes a moment. */
bool canEncode(Encoder encoder, int width, int height, bool tenBit, int failureSeconds = FAILURE_SECONDS);

/** The format of the frames it takes. */
AVPixelFormat inputFormat(Encoder encoder, bool tenBit);

/** Which one of two passes. The first one only writes notes for the second one. */
enum class Pass { Only, First, Second };

/**
 * Opens an encoder. The first of two passes leaves what it finds out in the folder of the encoding or in stats_out, and
 * the second one wants the latter as notes, which have to outlive it.
 */
CodecPtr openEncoder(Encoder encoder, const VideoEncoding& encoding, const VideoFormat& format, Pass pass = Pass::Only, char* notes = nullptr);
