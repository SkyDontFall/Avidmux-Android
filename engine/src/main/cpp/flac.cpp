// SPDX-License-Identifier: GPL-3.0-or-later
#include "flac.h"

#include <cstring>

namespace {

constexpr int INFO_SIZE = 34;

uint8_t crc8(const uint8_t* d, int size) {
    unsigned crc = 0;
    for (int i = 0; i < size; i++) {
        crc ^= d[i];
        for (int b = 0; b < 8; b++) crc = crc & 0x80 ? crc << 1 ^ 0x07 : crc << 1;
    }
    return static_cast<uint8_t>(crc);
}

uint16_t crc16(const uint8_t* d, int size) {
    static const auto table = [] {
        std::vector<uint16_t> t(256);
        for (unsigned n = 0; n < 256; n++) {
            unsigned crc = n << 8;
            for (int b = 0; b < 8; b++) crc = crc & 0x8000 ? crc << 1 ^ 0x8005 : crc << 1;
            t[n] = static_cast<uint16_t>(crc);
        }
        return t;
    }();
    unsigned crc = 0;
    for (int i = 0; i < size; i++) crc = (crc << 8 ^ table[(crc >> 8 ^ d[i]) & 0xFF]) & 0xFFFF;
    return static_cast<uint16_t>(crc);
}

/** Numbers are stored like characters in UTF-8, only up to 36 bits long. */
std::string coded(uint64_t n) {
    if (n < 0x80) return std::string(1, static_cast<char>(n));
    int more = 1;
    while (more < 6 && n >= 1ull << (6 + 5 * more)) more++;
    std::string s(1, static_cast<char>((0xFF00 >> (more + 1) & 0xFF) | n >> (6 * more)));
    for (int i = more - 1; i >= 0; i--) s += static_cast<char>(0x80 | (n >> (6 * i) & 0x3F));
    return s;
}

int codedSize(uint8_t first) {
    int ones = 0;
    while (ones < 8 && first & 0x80 >> ones) ones++;
    return ones ? ones : 1;
}

}  // namespace

FlacCopy::FlacCopy(const AVCodecParameters* from) {
    // MP4 and MKV may put the file's signature and a block header in front.
    if (from->extradata_size < INFO_SIZE) throw Error("The FLAC sound has no description.");
    const bool whole = from->extradata_size >= INFO_SIZE + 8 && !memcmp(from->extradata, "fLaC", 4);
    info_.assign(reinterpret_cast<const char*>(from->extradata) + (whole ? 8 : 0), INFO_SIZE);
}

void FlacCopy::renumber(AVPacket* pkt) {
    const uint8_t* d = pkt->data;
    if (pkt->size < 16 || d[0] != 0xFF || (d[1] & 0xFC) != 0xF8) throw Error("The FLAC sound is damaged.");
    const bool countsSamples = d[1] & 1;
    const int oldSize = codedSize(d[4]);
    const int block = d[2] >> 4, rate = d[2] & 15;
    const int extra = (block == 6 ? 1 : block == 7 ? 2 : 0) + (rate == 12 ? 1 : rate == 13 || rate == 14 ? 2 : 0);
    const uint8_t* rest = d + 4 + oldSize;
    const int body = pkt->size - 4 - oldSize - extra - 1 - 2;
    if (body <= 0) throw Error("The FLAC sound is damaged.");
    int samples = 0;
    if (block == 1) samples = 192;
    else if (block >= 2 && block <= 5) samples = 576 << (block - 2);
    else if (block == 6) samples = rest[0] + 1;
    else if (block == 7) samples = (rest[0] << 8 | rest[1]) + 1;
    else if (block >= 8) samples = 256 << (block - 8);

    std::string s(reinterpret_cast<const char*>(d), 4);
    s += coded(static_cast<uint64_t>(countsSamples ? samples_ : frames_));
    s.append(reinterpret_cast<const char*>(rest), extra);
    s += static_cast<char>(crc8(reinterpret_cast<const uint8_t*>(s.data()), static_cast<int>(s.size())));
    s.append(reinterpret_cast<const char*>(rest) + extra + 1, body);
    const uint16_t check16 = crc16(reinterpret_cast<const uint8_t*>(s.data()), static_cast<int>(s.size()));
    s += static_cast<char>(check16 >> 8);
    s += static_cast<char>(check16 & 0xFF);
    samples_ += samples;
    frames_++;

    AVPacket* fresh = av_packet_alloc();
    if (!fresh) throw std::bad_alloc();
    PacketPtr held(fresh);
    check(av_new_packet(fresh, static_cast<int>(s.size())), "FLAC sound");
    memcpy(fresh->data, s.data(), s.size());
    check(av_packet_copy_props(fresh, pkt), "FLAC sound");
    av_packet_unref(pkt);
    av_packet_move_ref(pkt, fresh);
}

void FlacCopy::describe(AVCodecParameters* to) const {
    std::string s = info_;
    // The smallest and largest frame are not known any more. Zero says so.
    memset(s.data() + 4, 0, 6);
    // The number of samples takes the last 36 bits before the checksum.
    s[13] = static_cast<char>((s[13] & 0xF0) | (samples_ >> 32 & 0x0F));
    for (int i = 0; i < 4; i++) s[14 + i] = static_cast<char>(samples_ >> (24 - 8 * i) & 0xFF);
    // Without a checksum, players do not compare it.
    memset(s.data() + 18, 0, 16);
    av_freep(&to->extradata);
    to->extradata = static_cast<uint8_t*>(av_mallocz(INFO_SIZE + AV_INPUT_BUFFER_PADDING_SIZE));
    if (!to->extradata) throw std::bad_alloc();
    memcpy(to->extradata, s.data(), INFO_SIZE);
    to->extradata_size = INFO_SIZE;
}
