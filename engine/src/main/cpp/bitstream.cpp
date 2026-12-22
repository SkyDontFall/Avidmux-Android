// SPDX-License-Identifier: GPL-3.0-or-later
#include "bitstream.h"

#include <cstring>

int nalLengthSize(const AVCodecParameters* par) {
    const uint8_t* e = par->extradata;
    if (par->codec_id == AV_CODEC_ID_H264 && par->extradata_size >= 7 && e[0] == 1)
        return (e[4] & 3) + 1;
    // hvcC: configurationVersion 1 (some old files have 0), never a start code.
    if (par->codec_id == AV_CODEC_ID_HEVC && par->extradata_size >= 23 && (e[0] || e[1] || e[2] > 1))
        return (e[21] & 3) + 1;
    return 0;
}

void forEachNal(const uint8_t* d, int size, int lengthSize,
                const std::function<void(const uint8_t*, int)>& f) {
    if (lengthSize) {
        int64_t at = 0;
        while (at + lengthSize < size) {
            uint32_t n = 0;
            for (int i = 0; i < lengthSize; i++) n = n << 8 | d[at + i];
            at += lengthSize;
            if (n > size - at) return;
            if (n) f(d + at, static_cast<int>(n));
            at += n;
        }
        return;
    }
    int start = -1;
    for (int i = 0; i + 2 < size;) {
        if (d[i + 2] > 1) {
            i += 3;
        } else if (d[i] == 0 && d[i + 1] == 0 && d[i + 2] == 1) {
            if (start >= 0) {
                int end = i;
                while (end > start && d[end - 1] == 0) end--;
                if (end > start) f(d + start, end - start);
            }
            start = i + 3;
            i += 3;
        } else {
            i++;
        }
    }
    if (start >= 0) {
        int end = size;
        while (end > start && d[end - 1] == 0) end--;
        if (end > start) f(d + start, end - start);
    }
}

bool isParameterSet(AVCodecID codec, const uint8_t* nal) {
    const int type = codec == AV_CODEC_ID_H264 ? nal[0] & 31 : nal[0] >> 1 & 63;
    return codec == AV_CODEC_ID_H264 ? type == 7 || type == 8 : type >= 32 && type <= 34;
}

bool isSequenceSet(AVCodecID codec, const uint8_t* nal) {
    return codec == AV_CODEC_ID_H264 ? (nal[0] & 31) == 7 : (nal[0] >> 1 & 63) == 33;
}

std::vector<std::string> parameterSets(const AVCodecParameters* par) {
    std::vector<std::string> sets;
    auto add = [&](const uint8_t* nal, int size) {
        while (size > 1 && nal[size - 1] == 0) size--;
        if (size > 0 && isParameterSet(par->codec_id, nal))
            sets.emplace_back(reinterpret_cast<const char*>(nal), size);
    };
    const uint8_t *d = par->extradata, *end = d + par->extradata_size;
    if (!nalLengthSize(par)) {
        forEachNal(d, par->extradata_size, 0, add);
        return sets;
    }
    auto run = [&](int count) {  // NAL units with 16-bit sizes
        for (; count > 0 && end - d >= 2; count--) {
            const int size = d[0] << 8 | d[1];
            d += 2;
            if (size > end - d) return;
            add(d, size);
            d += size;
        }
    };
    if (par->codec_id == AV_CODEC_ID_H264) {
        d += 6;
        run(d[-1] & 31);
        if (d < end) d++, run(d[-1]);
    } else {
        d += 23;
        for (int arrays = d[-1]; arrays > 0 && end - d >= 3; arrays--) d += 3, run(d[-2] << 8 | d[-1]);
    }
    return sets;
}

void rewriteNals(AVCodecID codec, AVPacket* pkt, int fromLength, int toLength, const std::vector<std::string>& sets) {
    std::vector<uint8_t> out;
    out.reserve(pkt->size + 1024);
    auto put = [&](const uint8_t* nal, size_t size) {
        if (!toLength) out.insert(out.end(), {0, 0, 0, 1});
        else if (toLength < 4 && size >> (8 * toLength)) throw Error("This video's packets are too large for the output.");
        for (int i = toLength - 1; i >= 0; i--) out.push_back(uint8_t(size >> (8 * i)));
        out.insert(out.end(), nal, nal + size);
    };
    bool own = false, added = sets.empty();
    forEachNal(pkt->data, pkt->size, fromLength, [&](const uint8_t* n, int) { own |= isSequenceSet(codec, n); });
    auto addSets = [&] {
        if (!added && !own)
            for (auto& s : sets) put(reinterpret_cast<const uint8_t*>(s.data()), s.size());
        added = true;
    };
    forEachNal(pkt->data, pkt->size, fromLength, [&](const uint8_t* n, int size) {
        // An access unit delimiter has to stay in front of everything else.
        const int type = codec == AV_CODEC_ID_H264 ? n[0] & 31 : n[0] >> 1 & 63;
        if (type != (codec == AV_CODEC_ID_H264 ? 9 : 35)) addSets();
        put(n, size);
    });
    AVBufferRef* buffer = av_buffer_alloc(out.size() + AV_INPUT_BUFFER_PADDING_SIZE);
    if (!buffer) throw std::bad_alloc();
    memcpy(buffer->data, out.data(), out.size());
    memset(buffer->data + out.size(), 0, AV_INPUT_BUFFER_PADDING_SIZE);
    av_buffer_unref(&pkt->buf);
    pkt->buf = buffer;
    pkt->data = buffer->data;
    pkt->size = static_cast<int>(out.size());
}

/** True if this SEI NAL carries a recovery point with recovery_frame_cnt == 0. */
static bool hasExactRecoveryPoint(const uint8_t* nal, int size) {
    std::vector<uint8_t> b;  // without emulation prevention bytes
    b.reserve(size);
    for (int i = 1, zeros = 0; i < size; i++) {
        if (zeros >= 2 && nal[i] == 3) {
            zeros = 0;
            continue;
        }
        zeros = nal[i] ? 0 : zeros + 1;
        b.push_back(nal[i]);
    }
    size_t at = 0;
    while (at + 2 < b.size()) {
        size_t type = 0, len = 0;
        while (at < b.size() && b[at] == 0xFF) type += b[at++];
        if (at < b.size()) type += b[at++];
        while (at < b.size() && b[at] == 0xFF) len += b[at++];
        if (at < b.size()) len += b[at++];
        // recovery_frame_cnt is ue(v); a leading 1 bit is the value 0.
        if (type == 6 && at < b.size()) return b[at] & 0x80;
        at += len;
    }
    return false;
}

static PictureInfo inspectH264(const AVPacket* pkt, int lengthSize) {
    PictureInfo r;
    bool idr = false, recovery = false, slice = false, ref = false;
    forEachNal(pkt->data, pkt->size, lengthSize, [&](const uint8_t* n, int size) {
        int type = n[0] & 31;
        if (type == 5) idr = true;
        if (type == 1 || type == 2 || type == 5) {
            slice = true;
            ref |= (n[0] >> 5 & 3) != 0;
        }
        if (type == 6 && !recovery) recovery = hasExactRecoveryPoint(n, size);
    });
    r.clean = idr;
    r.open = !idr && slice && recovery;
    r.reference = ref;
    r.empty = !slice;
    return r;
}

static PictureInfo inspectHevc(const AVPacket* pkt, int lengthSize) {
    PictureInfo r;
    int type = -1;
    forEachNal(pkt->data, pkt->size, lengthSize, [&](const uint8_t* n, int) {
        int t = n[0] >> 1 & 63;
        if (type < 0 && t < 32) type = t;
    });
    r.clean = type == 19 || type == 20;               // IDR
    r.open = type == 21 || (type >= 16 && type <= 18);  // CRA, BLA
    r.empty = type < 0;
    // RASL/RADL pictures are never referenced by the pictures that follow in output order.
    r.reference = !(type >= 6 && type <= 9);
    return r;
}

static PictureInfo inspectMpeg(const AVPacket* pkt, bool mpeg4) {
    PictureInfo r;
    const uint8_t* d = pkt->data;
    bool closedGop = false;
    r.empty = true;
    for (int i = 0; i + 5 < pkt->size; i++) {
        if (d[i] || d[i + 1] || d[i + 2] != 1) continue;
        int code = d[i + 3];
        if (!mpeg4 && code == 0xB8 && i + 7 < pkt->size) closedGop = d[i + 7] >> 6 & 1;
        if (mpeg4 ? code == 0xB6 : code == 0x00) {
            int type = mpeg4 ? d[i + 4] >> 6 : (d[i + 5] >> 3 & 7) - 1;  // 0 = I, 1 = P, 2 = B
            r.empty = mpeg4 && pkt->size <= 19;  // same limit FFmpeg uses for "not coded" VOPs
            r.clean = type == 0 && closedGop;
            r.open = type == 0 && !closedGop;
            r.bidirectional = type == 2;
            r.reference = type != 2;
            break;
        }
        i += 3;
    }
    return r;
}

static PictureInfo inspectAv1(const AVPacket* pkt) {
    PictureInfo r;
    const uint8_t* d = pkt->data;
    int at = 0;
    while (at < pkt->size) {
        int type = d[at] >> 3 & 15;
        bool extension = d[at] & 4, sized = d[at] & 2;
        at += extension ? 2 : 1;
        uint64_t len = pkt->size - at;
        if (sized) {
            len = 0;
            for (int i = 0; i < 8 && at < pkt->size; i++) {
                uint8_t v = d[at++];
                len |= uint64_t(v & 127) << (7 * i);
                if (!(v & 128)) break;
            }
        }
        if (at >= pkt->size || len > uint64_t(pkt->size - at)) break;
        if (type == 3 || type == 6) {  // frame header or frame
            // show_existing_frame = 0, frame_type = KEY_FRAME, show_frame = 1
            r.clean = (d[at] & 0xF0) == 0x10;
            break;
        }
        at += static_cast<int>(len);
    }
    return r;
}

static PictureInfo inspectVp9(const AVPacket* pkt) {
    PictureInfo r;
    if (pkt->size < 2) return r;
    int profile = (pkt->data[0] >> 5 & 1) | (pkt->data[0] >> 3 & 2);
    int bit = profile == 3 ? 2 : 3;  // position of show_existing_frame
    bool existing = pkt->data[0] >> bit & 1, inter = pkt->data[0] >> (bit - 1) & 1;
    r.clean = !existing && !inter;
    return r;
}

PictureInfo inspectPicture(const AVCodecParameters* par, int lengthSize, const AVPacket* pkt) {
    switch (par->codec_id) {
        case AV_CODEC_ID_H264: return inspectH264(pkt, lengthSize);
        case AV_CODEC_ID_HEVC: return inspectHevc(pkt, lengthSize);
        case AV_CODEC_ID_MPEG1VIDEO:
        case AV_CODEC_ID_MPEG2VIDEO: return inspectMpeg(pkt, false);
        case AV_CODEC_ID_MPEG4: return inspectMpeg(pkt, true);
        case AV_CODEC_ID_AV1: return inspectAv1(pkt);
        case AV_CODEC_ID_VP9: return inspectVp9(pkt);
        default: {
            PictureInfo r;
            r.clean = pkt->flags & AV_PKT_FLAG_KEY;
            r.empty = pkt->size == 0;
            return r;
        }
    }
}
