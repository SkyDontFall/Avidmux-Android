// SPDX-License-Identifier: GPL-3.0-or-later
#include "audio.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <numeric>

#include "mixer.h"

/** Decoders need a little sound from before the place they start at. */
constexpr int64_t WARM_UP = 500000000;

AudioReader::AudioReader(std::shared_ptr<const Media> media, int track, int64_t from, int64_t until, const AudioFormat& format)
    : media_(std::move(media)), track_(track), format_(format), buffer_(format.layout.nb_channels) {
    stream_ = media_ ? media_->soundStream(track) : nullptr;
    if (stream_) {
        const AVCodec* codec = avcodec_find_decoder(stream_->codecpar->codec_id);
        if (!codec)
            throw Error("This app cannot decode " + displayName(stream_->codecpar->codec_id) + " sound, so it can only be copied.");
        decoder_.reset(avcodec_alloc_context3(codec));
        check(avcodec_parameters_to_context(decoder_.get(), stream_->codecpar), "Audio decoder");
        decoder_->pkt_timebase = stream_->time_base;
        check(avcodec_open2(decoder_.get(), codec, nullptr), "Audio decoder");
        packets_ = SoundPackets::of(media_, track);
    }
    restart(from, until);
}

void AudioReader::restart(int64_t from, int64_t until) {
    for (auto& b : buffer_) b.clear();
    bufferStart_ = 0;
    consumed_ = silence_ = 0;
    waiting_.reset();
    swr_.reset();
    from_ = from;
    inputDone_ = false;
    finished_ = !stream_;
    if (finished_) return;
    avcodec_flush_buffers(decoder_.get());
    packets_->seek(from, until);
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

void AudioReader::feedSilence(int samples) {
    const auto format = static_cast<AVSampleFormat>(inFormat_);
    uint8_t** planes = nullptr;
    int stride;
    check(av_samples_alloc_array_and_samples(&planes, &stride, inChannels_, samples, format, 0), "Audio");
    av_samples_set_silence(planes, 0, samples, inChannels_, format);
    feed(const_cast<const uint8_t**>(planes), samples);
    av_freep(&planes[0]);
    av_freep(&planes);
}

std::vector<double> mixingMatrix(const AVChannelLayout& in, const AVChannelLayout& out) {
    // When it makes a mix quieter, FFmpeg divides 64 rows of 64 numbers, however many channels there are.
    constexpr size_t MOST = 64;
    std::vector<double> all(MOST * MOST), used;
    check(swr_build_matrix2(&in, &out, M_SQRT1_2, M_SQRT1_2, 0, 1, 1, all.data(), MOST, AV_MATRIX_ENCODING_NONE, nullptr), "Converting audio");
    for (int o = 0; o < out.nb_channels; o++) used.insert(used.end(), all.begin() + o * ptrdiff_t(MOST), all.begin() + o * ptrdiff_t(MOST) + in.nb_channels);
    return used;
}

void AudioReader::openResampler(const AVFrame* f) {
    AVChannelLayout in{};
    if (f->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC)
        av_channel_layout_default(&in, f->ch_layout.nb_channels);
    else
        check(av_channel_layout_copy(&in, &f->ch_layout), "Audio");
    SwrContext* swr = nullptr;
    // Both rates stay whole numbers, so the sound never drifts away from the picture.
    const int common = std::gcd(format_.speed, 100);
    int err = swr_alloc_set_opts2(&swr, &format_.layout, AV_SAMPLE_FMT_FLTP, format_.rate * (100 / common), &in,
                                  static_cast<AVSampleFormat>(f->format), f->sample_rate * (format_.speed / common), 0, nullptr);
    swr_.reset(swr);
    const int have = in.nb_channels, out = format_.layout.nb_channels;
    if (err >= 0 && format_.map.empty()) {
        // Mixing several channels into one must not go past full scale.
        err = av_opt_set_double(swr, "rematrix_maxval", 1, 0);
    } else if (err >= 0) {
        // The map counts the channels of the main video's track, so other sound is mixed to those first.
        const int inputs = format_.inputs > 0 ? format_.inputs : have;
        std::vector<double> mix(size_t(inputs) * have);
        if (inputs == have) {
            for (int c = 0; c < have; c++) mix[size_t(c) * have + c] = 1;
        } else {
            AVChannelLayout model{};
            av_channel_layout_default(&model, inputs);
            mix = mixingMatrix(in, model);
            av_channel_layout_uninit(&model);
        }
        std::vector<double> matrix(size_t(out) * have);
        for (int o = 0; o < out; o++)
            if (const int c = format_.map[o]; c >= 0 && c < inputs)
                std::copy_n(mix.begin() + long(c) * have, have, matrix.begin() + long(o) * have);
        if (err >= 0) err = swr_set_matrix(swr, matrix.data(), have);
    }
    av_channel_layout_uninit(&in);
    check(err, "Converting audio");
    check(swr_init(swr), "Converting audio");
}

bool AudioReader::decodeMore() {
    if (finished_) return false;
    // A gap can be hours long, so it is only made as far as somebody reads.
    if (silence_ > 0) {
        const int n = static_cast<int>(std::min<int64_t>(silence_, 8192));
        silence_ -= n;
        feedSilence(n);
        return true;
    }
    if (waiting_) {
        const FramePtr next = std::move(waiting_);
        feedFrame(next.get(), 0);
        return true;
    }
    FramePtr f = newFrame();
    int err = avcodec_receive_frame(decoder_.get(), f.get());
    if (err == AVERROR(EAGAIN)) {
        PacketPtr p = newPacket();
        while (!inputDone_) {
            if (!packets_->next(p.get())) {
                inputDone_ = true;
                avcodec_send_packet(decoder_.get(), nullptr);
            } else if (const int64_t time = packetTime(stream_, p.get());
                       time == AV_NOPTS_VALUE || time >= from_ - WARM_UP) {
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
        openResampler(f.get());
        inRate_ = f->sample_rate;
        inFormat_ = f->format;
        inChannels_ = f->ch_layout.nb_channels;
    }

    int skip = 0;
    if (f->best_effort_timestamp != AV_NOPTS_VALUE) {
        const int64_t at = av_rescale(av_rescale_q(f->best_effort_timestamp, stream_->time_base, NANO) - from_, inRate_, NANO.den);
        const int64_t gap = at - consumed_;
        // Containers round timestamps, so small differences are not real gaps.
        if (consumed_ == 0 ? gap > 0 : gap > inRate_ / 100) {
            silence_ = gap;
            waiting_ = std::move(f);
            return true;
        }
        if (consumed_ == 0 || gap < -inRate_ / 100) skip = static_cast<int>(std::min<int64_t>(-gap, f->nb_samples));
    }
    if (skip < f->nb_samples) feedFrame(f.get(), skip);
    return true;
}

/** All samples of a frame but the first ones. */
void AudioReader::feedFrame(const AVFrame* f, int skip) {
    const auto format = static_cast<AVSampleFormat>(f->format);
    const bool planar = av_sample_fmt_is_planar(format);
    const int step = av_get_bytes_per_sample(format) * (planar ? 1 : inChannels_);
    std::vector<const uint8_t*> data;
    for (int c = 0; c < (planar ? inChannels_ : 1); c++) data.push_back(f->extended_data[c] + int64_t(skip) * step);
    feed(data.data(), f->nb_samples - skip);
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
    // Moving the rest is only worth it when that is less than what goes.
    if (bufferStart_ > 1 << 16 && bufferStart_ * 2 > buffer_[0].size()) {
        for (auto& b : buffer_) b.erase(b.begin(), b.begin() + static_cast<long>(bufferStart_));
        bufferStart_ = 0;
    }
}

SoundStream::~SoundStream() = default;

SoundReport SoundStream::report() const { return {clipped_, mixer_ ? mixer_->lowest() : 1}; }

/** How much of a fade is there at this time. */
static double shareOf(const SoundTrack::Ramp& r, double time) { return std::clamp((time - r.zero) / (r.full - r.zero), 0.0, 1.0); }

SoundStream::SoundStream(const SoundTrack& track, const Layout& layout, const AVChannelLayout* channels, bool clips)
    : clips_(clips), track_(track), pieces_(piecesOf(track, layout)), gain_(static_cast<float>(track.gain)) {
    if (track.pitch < -12 || track.pitch > 12) throw Error("The pitch is not possible.");
    for (auto& r : track.ramps)
        if (!(r.zoneStart <= r.zoneEnd) || r.zero == r.full) throw Error("A fade of the sound is not possible.");
    for (size_t i = 1; i < track.curve.size(); i++)
        if (!(track.curve[i - 1].first < track.curve[i].first)) throw Error("The points of the volume curve are not in order.");
    format_.rate = track.rate;
    format_.inputs = track.inputs;
    format_.map = track.map;
    if (channels) check(av_channel_layout_copy(&format_.layout, channels), "Audio");
    else av_channel_layout_default(&format_.layout, track.channels);
    if (!track.map.empty() && int(track.map.size()) != format_.layout.nb_channels) throw Error("The channel settings do not fit.");
    length_ = sampleAt(layout.length);
    if (!track.parts.empty()) mixer_ = std::make_unique<Mixer>(track.parts, layout, format_);
    if (!track.shape.isNone()) shaper_ = std::make_unique<Shaper>(track.shape, format_.rate, format_.layout);
}

void SoundStream::seekPieces(int64_t sample) {
    if (sample == at_) return;
    at_ = sample;
    piece_ = 0;
}

int64_t SoundStream::warmUp(const Piece& p) const {
    const AVStream* st = p.media ? p.media->soundStream(p.track) : nullptr;
    const int in = st ? st->codecpar->sample_rate : 0;
    if (in <= 0 || in == format_.rate) return 0;
    const int64_t step = format_.rate / std::gcd(in, format_.rate), since = at_ - sampleAt(p.out);
    return since % step + (4096 + step - 1) / step * step;
}

BackwardReader::BackwardReader(std::shared_ptr<const Media> media, int track, int64_t from, const AudioFormat& format)
    : reader_(std::move(media), track, from - NANO.den, from, format), from_(from), rate_(format.rate), block_(format.layout.nb_channels, std::vector<float>(size_t(2) * format.rate)) {}

void BackwardReader::read(float** planes, int offset, int count) {
    while (count > 0) {
        if (!left_) {
            // One second at a time. The one before it is read too, so that the sound goes on from one to the next without a click.
            blocks_++;
            const int64_t end = from_ - (blocks_ - 1) * NANO.den;
            // A little more than needed, as changing the rate looks ahead.
            reader_.restart(end - 2 * NANO.den, end + NANO.den / 10);
            std::vector<float*> to;
            for (auto& b : block_) to.push_back(b.data());
            reader_.read(to.data(), 0, 2 * rate_);
            left_ = rate_;
        }
        const int n = std::min(count, left_);
        for (size_t c = 0; c < block_.size(); c++)
            for (int i = 0; i < n; i++) planes[c][offset + i] = block_[c][size_t(rate_ + left_ - 1 - i)];
        left_ -= n, offset += n, count -= n;
    }
}

void SoundStream::start(Voice& v, size_t piece) {
    const Piece& p = pieces_[piece];
    const Motion& m = p.motion;
    v.piece = SIZE_MAX;
    const bool changes = m.speed != 100 || m.hasRamp();
    // An even speed that changes the pitch is only another sample rate.
    const bool isRate = changes && !m.keepsPitch && !m.hasRamp() && !m.reversed;
    AudioFormat format = format_;
    if (isRate) format.speed = m.speed;
    // Resampling gives the same values only from places that are a whole number of samples apart at both rates,
    // and once it knows what came before. So a seek starts a little earlier, at such a place.
    const int64_t first = sampleAt(p.out);
    int64_t begin = std::max(first, at_ - (changes || m.reversed ? format_.rate / 4 : warmUp(p)));
    if (isRate) begin -= (begin - first) % 100;
    // How far from the start of the piece a sample is in the source, in nanoseconds. Counted from the sample itself, so that rounding never adds up.
    const double zero = m.hasRamp() ? m.timeOf(double(p.place)) : 0;
    const auto gone = [this, m, zero, start = p.place, out = p.out](int64_t sample) -> double {
        if (!m.hasRamp()) return double(av_rescale(av_rescale(sample, NANO.den, format_.rate) - out, m.speed, 100));
        const double time = double(sample) * NANO.den / format_.rate - double(out);
        return std::abs(m.placeOf(m.reversed ? zero - time : zero + time) - double(start));
    };
    // Whole samples there, so that a seek gives the same values as playing up to that place.
    const double toSamples = double(format_.rate) / double(NANO.den), before = std::floor(gone(begin) * toSamples + 1e-6);
    const auto from = changes && !isRate ? std::llround(before / toSamples) : std::llround(gone(begin)), until = std::llround(gone(sampleAt(p.out + p.length)));
    v.reversing = m.reversed;
    if (m.reversed) {
        v.backward = std::make_unique<BackwardReader>(p.media, p.track, p.from - from, format);
    } else {
        // Finding stretches that fit together needs a little more than what is heard.
        const int64_t start = p.from + from, end = p.from + until + (changes && !isRate ? NANO.den / 2 : 0);
        if (v.reader && v.reader->media() == p.media.get() && v.reader->track() == p.track && v.readerSpeed == format.speed) v.reader->restart(start, end);
        else v.reader = std::make_unique<AudioReader>(p.media, p.track, start, end, format);
        v.readerSpeed = format.speed;
    }
    v.tempo.reset(), v.glide.reset();
    if (changes && !isRate) {
        const auto place = [=](int64_t sample) { return gone(begin + sample) * toSamples - before; };
        if (m.keepsPitch) v.tempo = std::make_unique<Tempo>(format_.layout.nb_channels, format_.rate, [=](int64_t sample) { return std::llround(place(sample)); });
        else v.glide = std::make_unique<Glide>(format_.layout.nb_channels, place);
    }
    if (begin < at_) {
        std::vector<std::vector<float>> unused(format_.layout.nb_channels, std::vector<float>(at_ - begin));
        std::vector<float*> to;
        for (auto& u : unused) to.push_back(u.data());
        take(v, to.data(), 0, static_cast<int>(at_ - begin));
    }
    v.piece = piece, v.at = at_;
}

void SoundStream::take(Voice& v, float** planes, int offset, int count) {
    const auto in = [&](float** to, int at, int n) { v.reversing ? v.backward->read(to, at, n) : v.reader->read(to, at, n); };
    if (v.tempo) v.tempo->read(planes, offset, count, in);
    else if (v.glide) v.glide->read(planes, offset, count, in);
    else in(planes, offset, count);
}

void SoundStream::readPiece(Voice& v, size_t piece, float** planes, int offset, int count) {
    if (v.piece != piece || v.at != at_) start(v, piece);
    take(v, planes, offset, count);
    v.at += count;
    if (track_.file) return;
    for (const auto& r : track_.ramps)
        if (r.segment == int(piece))
            for (int i = 0; i < count; i++) {
                const auto share = float(shareOf(r, double(at_ + i) / format_.rate));
                for (int c = 0; c < format_.layout.nb_channels; c++) planes[c][offset + i] *= share;
            }
}

void SoundStream::seekClean(int64_t sample) {
    if (!track_.noise) return seekPieces(sample);
    if (sample == cleanAt_) return;
    // It learns what the noise is from what came before, so it starts at a whole second, at least one second earlier.
    cleanAt_ = std::max<int64_t>(0, sample / format_.rate - 1) * format_.rate;
    seekPieces(cleanAt_);
    cleaner_ = std::make_unique<NoiseRemover>(track_.noise, format_.rate, format_.layout);
    std::vector<std::vector<float>> unused(format_.layout.nb_channels, std::vector<float>(size_t(sample - cleanAt_)));
    std::vector<float*> to;
    for (auto& u : unused) to.push_back(u.data());
    readClean(to.data(), 0, int(sample - cleanAt_));
}

void SoundStream::readClean(float** planes, int offset, int count) {
    if (!track_.noise) return readPieces(planes, offset, count);
    cleaner_->read(planes, offset, count, [this](float** to, int o, int n) { readPieces(to, o, n); });
    cleanAt_ += count;
}

void SoundStream::pitched(float** planes, int offset, int count, int64_t at) {
    if (!track_.pitch) {
        seekClean(at);
        readClean(planes, offset, count);
        return;
    }
    if (at != pitchAt_) {
        // A tape that runs faster by the ratio makes it higher, and the Tempo brings back the length. Both remember a little of what
        // came before, so they start a quarter of a second earlier. The Tempo chooses its pieces by what it played before, so after a
        // seek the sound is the same as when playing up to there, but not each sample.
        const double ratio = std::pow(2.0, track_.pitch / 12.0);
        const int64_t begin = std::max<int64_t>(0, at - format_.rate / 4);
        seekClean(begin);
        pitchGlide_ = std::make_unique<Glide>(format_.layout.nb_channels, [ratio](int64_t k) { return double(k) * ratio; });
        pitchTempo_ = std::make_unique<Tempo>(format_.layout.nb_channels, format_.rate, [ratio](int64_t k) { return std::llround(double(k) / ratio); });
        pitchAt_ = begin;
        if (begin < at) {
            std::vector<std::vector<float>> unused(format_.layout.nb_channels, std::vector<float>(size_t(at - begin)));
            std::vector<float*> to;
            for (auto& u : unused) to.push_back(u.data());
            pitched(to.data(), 0, int(at - begin), begin);
        }
    }
    pitchTempo_->read(planes, offset, count, [this](float** to, int o, int n) {
        pitchGlide_->read(to, o, n, [this](float** from, int p, int m) { readClean(from, p, m); });
    });
    pitchAt_ = at + count;
}

void SoundStream::shaped(float** planes, int offset, int count, int64_t at) {
    if (shaper_ && at != shaperAt_) {
        // The filters remember what came before. So after a seek they hear the 200 ms before it, which gives what playing up to there gives.
        const int64_t from = std::max<int64_t>(0, at - format_.rate / 5);
        shaper_->reset();
        if (from < at) {
            std::vector<std::vector<float>> before(format_.layout.nb_channels, std::vector<float>(size_t(at - from)));
            std::vector<float*> to;
            for (auto& b : before) to.push_back(b.data());
            pitched(to.data(), 0, int(at - from), from);
            shaper_->process(to.data(), 0, int(at - from));
        }
        shaperAt_ = at;
    }
    pitched(planes, offset, count, at);
    if (shaper_) shaper_->process(planes, offset, count), shaperAt_ = at + count;
}

double SoundStream::envelope(int64_t sample) const {
    const double t = double(sample) / format_.rate;
    double db = 0;
    const auto& c = track_.curve;
    if (!c.empty()) {
        if (t <= c.front().first) db = c.front().second;
        else if (t >= c.back().first) db = c.back().second;
        else {
            const auto next = std::upper_bound(c.begin(), c.end(), t, [](double x, const std::pair<double, double>& p) { return x < p.first; });
            const auto& [t0, d0] = *(next - 1);
            const auto& [t1, d1] = *next;
            db = d0 + (d1 - d0) * (t - t0) / (t1 - t0);
        }
    }
    double factor = db ? std::pow(10.0, db / 20) : 1;
    for (const auto& r : track_.ramps)
        if (r.segment < 0 && t >= r.zoneStart && t < r.zoneEnd) factor *= shareOf(r, t);
    return factor;
}

void SoundStream::read(float** planes, int offset, int count) {
    if (mixer_) {
        mixer_->read(pos_, planes, offset, count);
        pos_ += count;
        return;
    }
    shaped(planes, offset, count, pos_);
    const bool shaping = !track_.curve.empty() || !track_.ramps.empty();
    if (gain_ != 1 || shaping) {
        std::vector<float> factors(size_t(count), gain_);
        if (shaping)
            for (int i = 0; i < count; i++) factors[size_t(i)] = float(gain_ * envelope(pos_ + i));
        for (int c = 0; c < format_.layout.nb_channels; c++)
            for (int i = 0; i < count; i++) {
                float& v = planes[c][offset + i];
                const float f = factors[size_t(i)];
                v *= f;
                if (clips_ && f > 1 && std::abs(v) > 1) clipped_++, v = v > 0 ? 1.f : -1.f;
            }
    }
    pos_ += count;
}

void SoundStream::readPieces(float** planes, int offset, int count) {
    while (count > 0) {
        while (piece_ < pieces_.size() && at_ >= endOf(piece_)) piece_++;
        if (piece_ == pieces_.size()) {
            for (int c = 0; c < format_.layout.nb_channels; c++) std::fill_n(planes[c] + offset, count, 0.f);
            at_ += count;
            return;
        }
        const int64_t end = endOf(piece_), both = piece_ + 1 < pieces_.size() ? std::min(end, sampleAt(pieces_[piece_ + 1].out)) : end;
        const int n = static_cast<int>(std::min<int64_t>(count, (at_ < both ? both : end) - at_));
        // After a transition, its second piece goes on.
        if (next_.piece == piece_) std::swap(now_, next_);
        readPiece(now_, piece_, planes, offset, n);
        if (at_ >= both) {
            std::vector<float*> to;
            mixed_.resize(size_t(format_.layout.nb_channels));
            for (auto& m : mixed_) m.resize(std::max(m.size(), size_t(n))), to.push_back(m.data());
            readPiece(next_, piece_ + 1, to.data(), 0, n);
            for (int i = 0; i < n; i++) {
                const float share = float(double(at_ + i - both) / double(end - both));
                for (size_t c = 0; c < to.size(); c++) planes[c][offset + i] += (to[c][i] - planes[c][offset + i]) * share;
            }
        }
        at_ += n;
        offset += n;
        count -= n;
    }
}

Loudness::Loudness(std::shared_ptr<const Media> media, int track, int channels, int inputs, std::vector<int> map)
    : media_(std::move(media)), track_(track) {
    const AVStream* st = media_->soundStream(track);
    if (!st) throw Error("The file has no such audio track.");
    if (!map.empty() && int(map.size()) != channels) throw Error("The channel settings do not fit.");
    // Another rate would hardly change the peaks.
    format_.rate = std::max(1000, st->codecpar->sample_rate);
    av_channel_layout_default(&format_.layout, channels);
    format_.inputs = inputs;
    format_.map = std::move(map);
    block_.assign(channels, std::vector<float>(size_t(format_.rate) / 100));
    for (auto& b : block_) planes_.push_back(b.data());
}

void Loudness::read(int64_t first, float* out, int count) {
    const auto sampleAt = [&](int64_t stretch) { return av_rescale_rnd(stretch * STRETCH, format_.rate, NANO.den, AV_ROUND_DOWN); };
    const Extent extent = media_->extent(track_);
    for (int i = 0; i < count; i++) {
        const int64_t n = first + i;
        if ((n + 1) * STRETCH <= extent.start || n * STRETCH >= extent.end) {
            out[i] = 0;
            continue;
        }
        if (n != next_) {
            if (reader_) reader_->restart(n * STRETCH, extent.end);
            else reader_ = std::make_unique<AudioReader>(media_, track_, n * STRETCH, extent.end, format_);
        }
        const int samples = static_cast<int>(sampleAt(n + 1) - sampleAt(n));
        reader_->read(planes_.data(), 0, samples);
        float peak = 0;
        for (const auto& b : block_)
            for (int k = 0; k < samples; k++) peak = std::max(peak, std::abs(b[k]));
        out[i] = peak;
        next_ = n + 1;
    }
}

double peakOf(const SoundTrack& track, const Layout& layout, const Progress& progress) {
    SoundTrack plain = track;
    // Normalizing comes before the volume curve and the fades.
    plain.gain = 1;
    plain.curve.clear();
    plain.ramps.clear();
    SoundStream sound(plain, layout);
    constexpr int BLOCK = 8192;
    std::vector<std::vector<float>> block(sound.format().layout.nb_channels, std::vector<float>(BLOCK));
    std::vector<float*> planes;
    for (auto& b : block) planes.push_back(b.data());
    float peak = 0;
    for (int64_t done = 0; done < sound.length(); done += BLOCK) {
        const int n = static_cast<int>(std::min<int64_t>(BLOCK, sound.length() - done));
        sound.read(planes.data(), 0, n);
        for (auto& b : block)
            for (int i = 0; i < n; i++) peak = std::max(peak, std::abs(b[i]));
        report(progress, double(done) / double(sound.length()));
    }
    report(progress, 1);
    return peak;
}

std::vector<std::pair<int64_t, int64_t>> silencesOf(const SoundTrack& track, const Layout& layout, double limit, int64_t shortestUs,
                                                     int64_t keepUs, const Progress& progress) {
    if (!(limit > 0 && limit < 1) || shortestUs <= 2 * keepUs || keepUs < 0) throw Error("The limit or the length of silence is not possible.");
    SoundStream sound(track, layout);
    const int rate = sound.format().rate;
    const int64_t shortest = av_rescale(shortestUs, rate, 1000000), keep = av_rescale(keepUs, rate, 1000000);
    const auto us = [&](int64_t sample) { return av_rescale(sample, 1000000, rate); };
    constexpr int BLOCK = 8192;
    std::vector<std::vector<float>> block(sound.format().layout.nb_channels, std::vector<float>(BLOCK));
    std::vector<float*> planes;
    for (auto& b : block) planes.push_back(b.data());
    std::vector<std::pair<int64_t, int64_t>> found;
    int64_t quietSince = 0;  // the first sample of the quiet stretch that goes on up to here
    const auto ended = [&](int64_t at) {
        if (at - quietSince >= shortest) found.emplace_back(us(quietSince + keep), us(at - keep));
    };
    const auto lim = static_cast<float>(limit);
    for (int64_t done = 0; done < sound.length(); done += BLOCK) {
        const int n = static_cast<int>(std::min<int64_t>(BLOCK, sound.length() - done));
        sound.read(planes.data(), 0, n);
        for (int i = 0; i < n; i++) {
            bool loud = false;
            for (auto& b : block) loud |= std::abs(b[i]) >= lim;
            if (loud) {
                ended(done + i);
                quietSince = done + i + 1;
            }
        }
        report(progress, double(done) / double(sound.length()));
    }
    ended(sound.length());
    report(progress, 1);
    return found;
}
