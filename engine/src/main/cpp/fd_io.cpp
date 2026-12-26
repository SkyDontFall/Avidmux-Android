// SPDX-License-Identifier: GPL-3.0-or-later
#include "fd_io.h"

#include <cstdio>
#include <unistd.h>
#ifdef _WIN32  // desktop tests only
#include <io.h>
#include <windows.h>
static int64_t fileSeek(int fd, int64_t off, int whence) { return _lseeki64(fd, off, whence); }
static int cutFile(int fd, int64_t size) { return _chsize_s(fd, size); }
/** Reads or writes at a place without using the file's position, which other threads may move. */
template <class F, class B>
static ssize_t transfer(F call, int fd, B* b, size_t n, int64_t at) {
    OVERLAPPED place{};
    place.Offset = static_cast<DWORD>(at);
    place.OffsetHigh = static_cast<DWORD>(at >> 32);
    DWORD done = 0;
    if (call(reinterpret_cast<HANDLE>(_get_osfhandle(fd)), b, static_cast<DWORD>(n), &done, &place)) return done;
    if (GetLastError() == ERROR_HANDLE_EOF) return 0;
    errno = EIO;
    return -1;
}
static ssize_t readAt(int fd, void* b, size_t n, int64_t at) { return transfer(ReadFile, fd, b, n, at); }
static ssize_t writeAt(int fd, const void* b, size_t n, int64_t at) { return transfer(WriteFile, fd, b, n, at); }
static int64_t spaceFor(int) { return -1; }
#else
#include <sys/statvfs.h>
static int64_t spaceFor(int fd) {
    struct statvfs64 s {};
    return fstatvfs64(fd, &s) ? -1 : int64_t(s.f_bavail) * int64_t(s.f_frsize);
}
static int64_t fileSeek(int fd, int64_t off, int whence) { return lseek64(fd, off, whence); }
static int cutFile(int fd, int64_t size) { return ftruncate64(fd, size); }
static ssize_t readAt(int fd, void* b, size_t n, int64_t at) { return pread64(fd, b, n, at); }
static ssize_t writeAt(int fd, const void* b, size_t n, int64_t at) {
    return pwrite64(fd, b, n, at);
}
#endif

Io::Io(bool writing) {
    const int bufferSize = 256 * 1024;
    auto* buffer = static_cast<unsigned char*>(av_malloc(bufferSize));
    if (buffer)
        avio_ = avio_alloc_context(buffer, bufferSize, writing, this, writing ? nullptr : &read,
                                   writing ? &write : nullptr, &seek);
    if (avio_) return;
    av_free(buffer);
    throw std::bad_alloc();
}

Io::~Io() {
    av_freep(&avio_->buffer);
    avio_context_free(&avio_);
}

void Io::requireReadable() const {
    if (failed_)
        throw Error("The file could not be read to its end. Its storage may have been disconnected, or another app has changed the file.");
}

int Io::read(void* self, uint8_t* buf, int size) {
    auto* io = static_cast<Io*>(self);
    int n = io->onRead_ ? io->onRead_(io->pos_) : 0;
    if (!n) n = io->readFrom(io->pos_, buf, size);
    if (n < 0) {
        io->failed_ = true;
        return n;
    }
    if (n == 0) {
        io->failed_ |= io->pos_ < io->expected_;
        return AVERROR_EOF;
    }
    io->pos_ += n;
    return n;
}

int Io::write(void* self, const uint8_t* buf, int size) {
    auto* io = static_cast<Io*>(self);
    if (const int err = io->writeTo(io->pos_, buf, size); err < 0) return err;
    io->pos_ += size;
    return size;
}

int64_t Io::seek(void* self, int64_t offset, int whence) {
    auto* io = static_cast<Io*>(self);
    auto end = [&] {
        const int64_t size = io->size();
        // Demuxers do not even try to read what lies behind the end.
        io->failed_ |= size < io->expected_;
        return size;
    };
    switch (whence & ~AVSEEK_FORCE) {
        case AVSEEK_SIZE: return end();
        case SEEK_SET: break;
        case SEEK_CUR: offset += io->pos_; break;
        case SEEK_END: offset += end(); break;
        default: return AVERROR(EINVAL);
    }
    if (offset < 0) return AVERROR(EINVAL);
    return io->pos_ = offset;
}

FdIo::FdIo(int fd, bool writing) : Io(writing), fd_(dup(fd)) {
    if (fd_ < 0) throw Error("The file could not be opened.");
    if (fileSeek(fd_, 0, SEEK_CUR) >= 0) return;
    close(fd_);
    throw Error("This file is a stream that cannot be rewound. Copy it to the phone's storage "
                "first, then open the copy.");
}

FdIo::~FdIo() { close(fd_); }

int64_t FdIo::size() const { return fileSeek(fd_, 0, SEEK_END); }

void FdIo::empty() {
    if (cutFile(fd_, 0)) throw Error("The output file cannot be written.");
}

int64_t FdIo::freeSpace() const { return spaceFor(fd_); }

int FdIo::readFrom(int64_t at, uint8_t* buf, int size) {
    ssize_t n;
    do n = readAt(fd_, buf, size, at);
    while (n < 0 && errno == EINTR);
    return n < 0 ? AVERROR(errno) : static_cast<int>(n);
}

int FdIo::writeTo(int64_t at, const uint8_t* buf, int size) {
    int done = 0;
    while (done < size) {
        const ssize_t n = writeAt(fd_, buf + done, size - done, at + done);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return AVERROR(n < 0 ? errno : EIO);
        done += static_cast<int>(n);
    }
    return size;
}
