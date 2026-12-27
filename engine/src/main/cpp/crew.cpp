// SPDX-License-Identifier: GPL-3.0-or-later
#include "crew.h"

#include <algorithm>
#include <atomic>
#include <condition_variable>
#include <exception>
#include <mutex>
#include <thread>
#include <vector>

namespace {

class Crew {
public:
    Crew() {
        const int helpers = std::clamp(int(std::thread::hardware_concurrency()) - 1, 0, 7);
        for (int i = 0; i < helpers; i++) std::thread([this] { help(); }).detach();
        helpers_ = helpers;
    }

    void run(int parts, const std::function<void(int)>& job) {
        const std::unique_lock use(use_, std::try_to_lock);
        if (!use || parts < 2 || !helpers_) {
            for (int i = 0; i < parts; i++) job(i);
            return;
        }
        {
            std::lock_guard lock(lock_);
            job_ = &job, parts_ = parts, next_ = 0, open_ = parts, problem_ = nullptr;
            round_++;
        }
        begin_.notify_all();
        work(job);
        std::unique_lock lock(lock_);
        end_.wait(lock, [this] { return !open_ && !inside_; });
        job_ = nullptr;
        if (problem_) std::rethrow_exception(problem_);
    }

private:
    void work(const std::function<void(int)>& job) {
        for (int i; (i = next_++) < parts_;) {
            std::exception_ptr problem;
            try {
                job(i);
            } catch (...) {
                problem = std::current_exception();
            }
            std::lock_guard lock(lock_);
            if (problem && !problem_) problem_ = problem;
            open_--;
        }
    }

    void help() {
        uint64_t seen = 0;
        for (;;) {
            const std::function<void(int)>* job;
            {
                std::unique_lock lock(lock_);
                begin_.wait(lock, [&] { return round_ != seen; });
                seen = round_;
                if (!(job = job_)) continue;
                inside_++;
            }
            work(*job);
            {
                std::lock_guard lock(lock_);
                inside_--;
            }
            end_.notify_one();
        }
    }

    std::mutex use_, lock_;
    std::condition_variable begin_, end_;
    const std::function<void(int)>* job_ = nullptr;
    std::atomic<int> next_{0};
    int parts_ = 0, open_ = 0, inside_ = 0, helpers_ = 0;
    uint64_t round_ = 0;
    std::exception_ptr problem_;
};

}  // namespace

void inParts(int parts, const std::function<void(int)>& job) {
    // Never deleted, as its threads wait until the app ends.
    static Crew* const crew = new Crew;
    crew->run(parts, job);
}

void inRows(int rows, const std::function<void(int, int)>& job) {
    const int parts = std::clamp(rows / 64, 1, 16);
    const auto at = [&](int i) { return i == parts ? rows : int(int64_t(rows) * i / parts) / 2 * 2; };
    inParts(parts, [&](int i) { job(at(i), at(i + 1)); });
}
