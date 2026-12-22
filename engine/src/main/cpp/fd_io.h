// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "common.h"

/**
 * FFmpeg I/O on a file descriptor with its own position, so several readers can share one file.
 * Takes a duplicate of the descriptor; the caller keeps ownership of the one passed in.
 */
class FdIo {
public:
    FdIo(int fd, bool write);
    ~FdIo();
    FdIo(const FdIo&) = delete;
    FdIo& operator=(const FdIo&) = delete;

    AVIOContext* context() const { return avio_; }
    int64_t size() const;
    int fd() const { return fd_; }
    /** Bytes the app may still write to this file's storage, or -1 if unknown. */
    int64_t freeSpace() const;
    /** Called with the position before each read. An FFmpeg error code instead of 0 makes the read fail. */
    void onRead(std::function<int(int64_t)> f) { onRead_ = std::move(f); }

private:
    static int read(void* self, uint8_t* buf, int size);
    static int write(void* self, const uint8_t* buf, int size);
    static int64_t seek(void* self, int64_t offset, int whence);

    int fd_;
    int64_t pos_ = 0;
    std::function<int(int64_t)> onRead_;
    AVIOContext* avio_ = nullptr;
};
