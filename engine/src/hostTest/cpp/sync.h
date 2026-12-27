// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "source.h"

/**
 * Decodes a track of a test clip and returns when each beep starts, in seconds. Louder parts less than
 * gap apart count as one beep. With continuous, times come from counting samples after the first one,
 * like a player that ignores small gaps would.
 */
inline std::vector<double> beepTimes(const Source& s, int track, double gap = 0.3, bool continuous = false) {
    Format f = s.open();
    int stream = -1;
    for (unsigned i = 0, n = 0; i < f.ctx->nb_streams; i++)
        if (f.ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO && int(n++) == track) stream = i;
    std::vector<double> beeps;
    if (stream < 0) return beeps;
    AVStream* st = f.ctx->streams[stream];
    const AVCodec* codec = avcodec_find_decoder(st->codecpar->codec_id);
    CodecPtr c(avcodec_alloc_context3(codec));
    check(avcodec_parameters_to_context(c.get(), st->codecpar), "audio");
    c->pkt_timebase = st->time_base;
    check(avcodec_open2(c.get(), codec, nullptr), "audio");
    PacketPtr p = newPacket();
    FramePtr fr = newFrame();
    double lastLoud = -9, next = -1e9;
    bool eof = false;
    while (true) {
        int err = avcodec_receive_frame(c.get(), fr.get());
        if (err == AVERROR(EAGAIN) && !eof) {
            err = av_read_frame(f.ctx.get(), p.get());
            if (err < 0) eof = true, avcodec_send_packet(c.get(), nullptr);
            else if (p->stream_index == stream) avcodec_send_packet(c.get(), p.get());
            av_packet_unref(p.get());
            continue;
        }
        if (err < 0) break;
        double t0 = fr->best_effort_timestamp * av_q2d(st->time_base);
        if (continuous && next > -1e8) t0 = next;
        next = t0 + double(fr->nb_samples) / fr->sample_rate;
        for (int i = 0; i < fr->nb_samples; i++) {
            double v = 0;
            if (fr->format == AV_SAMPLE_FMT_FLTP) v = reinterpret_cast<float*>(fr->data[0])[i];
            else if (fr->format == AV_SAMPLE_FMT_FLT) v = reinterpret_cast<float*>(fr->data[0])[i * fr->ch_layout.nb_channels];
            else if (fr->format == AV_SAMPLE_FMT_S16P) v = reinterpret_cast<int16_t*>(fr->data[0])[i] / 32768.;
            else if (fr->format == AV_SAMPLE_FMT_S16) v = reinterpret_cast<int16_t*>(fr->data[0])[i * fr->ch_layout.nb_channels] / 32768.;
            else if (fr->format == AV_SAMPLE_FMT_S32P) v = reinterpret_cast<int32_t*>(fr->data[0])[i] / 2147483648.;
            else if (fr->format == AV_SAMPLE_FMT_S32) v = reinterpret_cast<int32_t*>(fr->data[0])[i * fr->ch_layout.nb_channels] / 2147483648.;
            else throw Error(std::string("The test cannot read ") + av_get_sample_fmt_name(static_cast<AVSampleFormat>(fr->format)));
            const double t = t0 + double(i) / fr->sample_rate;
            if (std::abs(v) > 0.1) {
                if (t - lastLoud > gap) beeps.push_back(t);
                lastLoud = t;
            }
        }
    }
    return beeps;
}

/**
 * How late sound is compared with the picture, in seconds. Beeps belong to whole seconds of content
 * and frame n of a clip to n/25 s, so the content time at each beep should be a whole number.
 * Picture time is taken from frame anchor, which shows firstCode; beeps before it are ignored.
 */
inline double worstSyncError(const Source& s, int track, int anchor, int firstCode, int* beepCount) {
    const double tb = av_q2d(s.video()->time_base);
    const double contentMinusClock = firstCode / 25.0 - s.frame(anchor).pts * tb;
    double worst = 0;
    auto beeps = beepTimes(s, track);
    int n = 0;
    for (double b : beeps) {
        const double content = b + contentMinusClock;
        if (content < firstCode / 25.0 - 0.02) continue;
        // A cut inside a beep makes that beep start at the cut.
        if (content - firstCode / 25.0 < 0.15 && std::abs(content - std::round(content)) > 0.02) continue;
        const double e = content - std::round(content);
        if (std::abs(e) > std::abs(worst)) worst = e;
        n++;
    }
    if (beepCount) *beepCount = n;
    return worst;
}
