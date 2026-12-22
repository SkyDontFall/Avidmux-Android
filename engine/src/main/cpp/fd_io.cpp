// SPDX-License-Identifier: GPL-3.0-or-later
#include "fd_io.h"

#include <cerrno>
#include <cstdio>
#include <unistd.h>
#ifdef _WIN32  // desktop tests only
#include <io.h>
static int64_t fileSeek(int fd, int64_t off, int whence) { return _lseeki64(fd, off, whence); }
static ssize_t readAt(int fd, void* b, size_t n, int64_t at) {
    return fileSeek(fd, at, SEEK_SET) < 0 ? -1 : ::read(fd, b, n);
}
static ssize_t writeAt(int fd, const void* b, size_t n, int64_t at) {
    return fileSeek(fd, at, SEEK_SET) < 0 ? -1 : ::write(fd, b, n);
}
static int64_t spaceFor(int) { return -1; }
#else
#include <sys/statvfs.h>
static int64_t spaceFor(int fd) {
    struct statvfs64 s {};
    return fstatvfs64(fd, &s) ? -1 : int64_t(s.f_bavail) * int64_t(s.f_frsize);
}
static int64_t fileSeek(int fd, int64_t off, int whence) { return lseek64(fd, off, whence); }
static ssize_t readAt(int fd, void* b, size_t n, int64_t at) { return pread64(fd, b, n, at); }
static ssize_t writeAt(int fd, const void* b, size_t n, int64_t at) {
    return pwrite64(fd, b, n, at);
}
#endif

FdIo::FdIo(int fd, bool writing) : fd_(dup(fd)) {
    if (fd_ < 0) throw Error("The file could not be opened.");
    if (fileSeek(fd_, 0, SEEK_CUR) < 0) {
        close(fd_);
        throw Error("This file is a stream that cannot be rewound. Copy it to the phone's storage "
                    "first, then open the copy.");
    }
    const int bufferSize = 256 * 1024;
    auto* buffer = static_cast<unsigned char*>(av_malloc(bufferSize));
    if (buffer)
        avio_ = avio_alloc_context(buffer, bufferSize, writing, this, writing ? nullptr : &read,
                                   writing ? &write : nullptr, &seek);
    if (!avio_) {
        av_free(buffer);
        close(fd_);
        throw std::bad_alloc();
    }
}

FdIo::~FdIo() {
    av_freep(&avio_->buffer);
    avio_context_free(&avio_);
    close(fd_);
}

int64_t FdIo::size() const { return fileSeek(fd_, 0, SEEK_END); }

int64_t FdIo::freeSpace() const { return spaceFor(fd_); }

int FdIo::read(void* self, uint8_t* buf, int size) {
    auto* io = static_cast<FdIo*>(self);
    if (io->onRead_)
        if (int err = io->onRead_(io->pos_)) return err;
    ssize_t n;
    do n = readAt(io->fd_, buf, size, io->pos_);
    while (n < 0 && errno == EINTR);
    if (n < 0) return AVERROR(errno);
    if (n == 0) return AVERROR_EOF;
    io->pos_ += n;
    return static_cast<int>(n);
}

int FdIo::write(void* self, const uint8_t* buf, int size) {
    auto* io = static_cast<FdIo*>(self);
    int done = 0;
    while (done < size) {
        ssize_t n = writeAt(io->fd_, buf + done, size - done, io->pos_);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return AVERROR(n < 0 ? errno : EIO);
        io->pos_ += n;
        done += static_cast<int>(n);
    }
    return size;
}

int64_t FdIo::seek(void* self, int64_t offset, int whence) {
    auto* io = static_cast<FdIo*>(self);
    switch (whence & ~AVSEEK_FORCE) {
        case AVSEEK_SIZE: return io->size();
        case SEEK_SET: break;
        case SEEK_CUR: offset += io->pos_; break;
        case SEEK_END: offset += io->size(); break;
        default: return AVERROR(EINVAL);
    }
    if (offset < 0) return AVERROR(EINVAL);
    return io->pos_ = offset;
}
