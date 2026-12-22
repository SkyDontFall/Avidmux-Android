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

private:
    static int read(void* self, uint8_t* buf, int size);
    static int write(void* self, const uint8_t* buf, int size);
    static int64_t seek(void* self, int64_t offset, int whence);

    int fd_;
    int64_t pos_ = 0;
    AVIOContext* avio_ = nullptr;
};
