// SPDX-License-Identifier: GPL-3.0-or-later
#include "audio.h"

#include <algorithm>
#include <cstring>

AudioReader::AudioReader(const Segment& segment, int track, const AudioFormat& format)
    : source_(*segment.source), format_(format), buffer_(format.layout.nb_channels) {
    const AVFormatContext* in = source_.format().ctx.get();
    for (unsigned i = 0, n = 0; i < in->nb_streams; i++)
        if (in->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO && int(n++) == track)
            stream_ = static_cast<int>(i);
    if (stream_ < 0) {
        finished_ = true;
        return;
    }
    const AVStream* st = in->streams[stream_];
    const AVCodec* codec = avcodec_find_decoder(st->codecpar->codec_id);
    if (!codec)
        throw Error(std::string("This app cannot decode the video's ") +
                    avcodec_get_name(st->codecpar->codec_id) + " audio, so it cannot re-encode it.");
    decoder_.reset(avcodec_alloc_context3(codec));
    check(avcodec_parameters_to_context(decoder_.get(), st->codecpar), "Audio decoder");
    decoder_->pkt_timebase = timeBase_ = st->time_base;
    check(avcodec_open2(decoder_.get(), codec, nullptr), "Audio decoder");
    start_ = av_rescale_q(source_.frame(segment.first).pts, source_.video()->time_base, timeBase_);
    reader_ = std::make_unique<PacketReader>(source_, true);
    reader_->seek(readFrom(source_, source_.frames()[segment.first]));
}

AudioReader::~AudioReader() = default;

void AudioReader::feed(const uint8_t** data, int samples) {
    const int room = swr_get_out_samples(swr_.get(), samples);
    if (room <= 0) return;
    std::vector<uint8_t*> out;
    std::vector<size_t> before;
    for (auto& b : buffer_) {
        before.push_back(b.size());
        b.resize(b.size() + room);
        out.push_back(reinterpret_cast<uint8_t*>(b.data() + before.back()));
    }
    const int got = check(swr_convert(swr_.get(), out.data(), room, data, samples), "Converting audio");
    for (size_t c = 0; c < buffer_.size(); c++) buffer_[c].resize(before[c] + got);
    if (data) consumed_ += samples;
}

void AudioReader::feedSilence(int64_t samples) {
    const auto format = static_cast<AVSampleFormat>(inFormat_);
    uint8_t** planes = nullptr;
    int stride;
    while (samples > 0) {
        const int n = static_cast<int>(std::min<int64_t>(samples, 8192));
        check(av_samples_alloc_array_and_samples(&planes, &stride, inChannels_, n, format, 0), "Audio");
        av_samples_set_silence(planes, 0, n, inChannels_, format);
        feed(const_cast<const uint8_t**>(planes), n);
        av_freep(&planes[0]);
        av_freep(&planes);
        samples -= n;
    }
}

bool AudioReader::decodeMore() {
    if (finished_) return false;
    FramePtr f = newFrame();
    int err = avcodec_receive_frame(decoder_.get(), f.get());
    if (err == AVERROR(EAGAIN)) {
        PacketPtr p = newPacket();
        int index;
        while (!inputDone_) {
            if (!reader_->next(p.get(), index)) {
                inputDone_ = true;
                avcodec_send_packet(decoder_.get(), nullptr);
            } else if (p->stream_index == stream_) {
                avcodec_send_packet(decoder_.get(), p.get());  // damaged packets become a gap
                break;
            }
            av_packet_unref(p.get());
        }
        return true;
    }
    if (err == AVERROR_EOF) {
        if (swr_) feed(nullptr, 0);
        finished_ = true;
        return false;
    }
    if (err < 0) return true;

    if (!swr_ || f->sample_rate != inRate_ || f->format != inFormat_ ||
        f->ch_layout.nb_channels != inChannels_) {
        if (swr_) {  // the format changed part-way; carry the position over
            feed(nullptr, 0);
            consumed_ = av_rescale(consumed_, f->sample_rate, inRate_);
        }
        AVChannelLayout in{};
        if (f->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC)
            av_channel_layout_default(&in, f->ch_layout.nb_channels);
        else
            check(av_channel_layout_copy(&in, &f->ch_layout), "Audio");
        SwrContext* swr = nullptr;
        err = swr_alloc_set_opts2(&swr, &format_.layout, AV_SAMPLE_FMT_FLTP, format_.rate, &in,
                                  static_cast<AVSampleFormat>(f->format), f->sample_rate, 0, nullptr);
        av_channel_layout_uninit(&in);
        swr_.reset(swr);
        check(err, "Converting audio");
        check(swr_init(swr), "Converting audio");
        inRate_ = f->sample_rate;
        inFormat_ = f->format;
        inChannels_ = f->ch_layout.nb_channels;
    }

    int skip = 0;
    if (f->best_effort_timestamp != AV_NOPTS_VALUE) {
        const int64_t at = av_rescale_q(f->best_effort_timestamp - start_, timeBase_, {1, inRate_});
        const int64_t gap = at - consumed_;
        // Containers round timestamps, so small differences are not real gaps.
        if (consumed_ == 0 ? gap > 0 : gap > inRate_ / 100) feedSilence(gap);
        else if (consumed_ == 0 || gap < -inRate_ / 100) skip = static_cast<int>(std::min<int64_t>(-gap, f->nb_samples));
    }
    if (skip >= f->nb_samples) return true;
    const auto format = static_cast<AVSampleFormat>(f->format);
    const bool planar = av_sample_fmt_is_planar(format);
    const int step = av_get_bytes_per_sample(format) * (planar ? 1 : inChannels_);
    std::vector<const uint8_t*> data;
    for (int c = 0; c < (planar ? inChannels_ : 1); c++) data.push_back(f->extended_data[c] + int64_t(skip) * step);
    feed(data.data(), f->nb_samples - skip);
    return true;
}

void AudioReader::read(float** planes, int offset, int count) {
    while (buffer_[0].size() - bufferStart_ < size_t(count) && decodeMore()) {
    }
    const int have = static_cast<int>(std::min<size_t>(count, buffer_[0].size() - bufferStart_));
    for (size_t c = 0; c < buffer_.size(); c++) {
        memcpy(planes[c] + offset, buffer_[c].data() + bufferStart_, have * sizeof(float));
        memset(planes[c] + offset + have, 0, (count - have) * sizeof(float));
    }
    bufferStart_ += have;
    if (bufferStart_ > 1 << 16) {
        for (auto& b : buffer_) b.erase(b.begin(), b.begin() + static_cast<long>(bufferStart_));
        bufferStart_ = 0;
    }
}
