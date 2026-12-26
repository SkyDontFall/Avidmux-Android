// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cerrno>

#include "common.h"

/** FFmpeg I/O on something that can be read, or written, at any place. */
class Io {
public:
    virtual ~Io();
    Io(const Io&) = delete;
    Io& operator=(const Io&) = delete;

    AVIOContext* context() const { return avio_; }
    virtual int64_t size() const = 0;
    /** For a file that others may shorten: ending before this size counts as a failed read. */
    void expectSize(int64_t size) { expected_ = size; }
    /**
     * Throws if a read has failed since this was opened. Demuxers can take that for the end of the file, or for damage
     * that they skip.
     */
    void requireReadable() const;
    /** Called with the position before each read. An FFmpeg error code instead of 0 makes the read fail. */
    void onRead(std::function<int(int64_t)> f) { onRead_ = std::move(f); }

protected:
    explicit Io(bool writing);
    /** Up to size bytes from this place: how many there were, 0 at the end, or an FFmpeg error code. */
    virtual int readFrom(int64_t at, uint8_t* buf, int size) = 0;
    /** All of them, or an FFmpeg error code. */
    virtual int writeTo(int64_t, const uint8_t*, int) { return AVERROR(ENOSYS); }

private:
    static int read(void* self, uint8_t* buf, int size);
    static int write(void* self, const uint8_t* buf, int size);
    static int64_t seek(void* self, int64_t offset, int whence);

    int64_t pos_ = 0, expected_ = 0;
    bool failed_ = false;
    std::function<int(int64_t)> onRead_;
    AVIOContext* avio_ = nullptr;
};

/**
 * One file, with a position of its own, so several readers can share it. Takes a duplicate of the descriptor; the caller
 * keeps ownership of the one passed in.
 */
class FdIo : public Io {
public:
    FdIo(int fd, bool writing);
    ~FdIo() override;

    int64_t size() const override;
    int fd() const { return fd_; }
    /** Leaves nothing in the file. */
    void empty();
    /** Bytes the app may still write to this file's storage, or -1 if unknown. */
    int64_t freeSpace() const;

    int readFrom(int64_t at, uint8_t* buf, int size) override;
    int writeTo(int64_t at, const uint8_t* buf, int size) override;

private:
    int fd_;
};
