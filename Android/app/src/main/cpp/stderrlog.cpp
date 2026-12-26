/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

#include "stderrlog.h"

#include <android/log.h>

#include <fcntl.h>
#include <pthread.h>
#include <unistd.h>

#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <deque>
#include <mutex>
#include <utility>
#include <vector>

namespace stderrlog {

namespace {

constexpr char kLogTag[] = "rime-native";
constexpr size_t kMaxLines = 2000;
constexpr size_t kMaxBytes = 256 * 1024;
constexpr size_t kReadBufferSize = 64 * 1024;

struct Ring {
    std::mutex mutex;
    std::deque<std::string> lines;
    size_t bytes = 0;
    // bytes of the line that has not been terminated with '\n' yet
    std::string pending;
};

// Never destroyed: the reader thread may still be running at static destruction.
Ring &ring() {
    static Ring *instance = new Ring();
    return *instance;
}

// Appends a line, dropping the oldest ones once a cap is reached. Requires the lock.
void appendLine(Ring &ring, const std::string &line) {
    while (!ring.lines.empty() &&
           (ring.lines.size() >= kMaxLines || ring.bytes + line.size() > kMaxBytes)) {
        ring.bytes -= ring.lines.front().size();
        ring.lines.pop_front();
    }
    ring.bytes += line.size();
    ring.lines.push_back(line);
}

// Splits a chunk into lines and returns the completed ones. Requires the lock.
std::vector<std::string> consume(Ring &ring, const char *data, size_t size) {
    std::vector<std::string> completed;
    size_t begin = 0;
    while (begin < size) {
        const auto *newline =
                static_cast<const char *>(std::memchr(data + begin, '\n', size - begin));
        const size_t end = newline ? static_cast<size_t>(newline - data) : size;
        for (size_t i = begin; i < end; ++i) {
            // a NUL byte would truncate the line wherever it is passed as a C string
            if (data[i] == '\0') {
                continue;
            }
            ring.pending.push_back(data[i]);
            if (ring.pending.size() >= kMaxBytes) {
                // a line that never ends must not grow without bound
                completed.push_back(ring.pending);
                ring.pending.clear();
            }
        }
        if (newline) {
            completed.push_back(ring.pending);
            ring.pending.clear();
        }
        begin = end + 1;
    }
    return completed;
}

// Keeps draining the pipe. It must never write to fd 2 itself.
void *readerMain(void *argument) {
    const int readEnd = static_cast<int>(reinterpret_cast<intptr_t>(argument));
    pthread_setname_np(pthread_self(), "rime-stderr");
    Ring &shared = ring();
    std::vector<char> buffer(kReadBufferSize);
    for (;;) {
        const ssize_t count = read(readEnd, buffer.data(), buffer.size());
        if (count == 0) {
            break;
        }
        if (count < 0) {
            if (errno == EINTR) {
                continue;
            }
            __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                                "stderr capture stopped: read() failed with errno %d",
                                errno);
            break;
        }
        std::vector<std::string> completed;
        {
            std::lock_guard<std::mutex> lock(shared.mutex);
            completed = consume(shared, buffer.data(), static_cast<size_t>(count));
            for (const auto &line: completed) {
                appendLine(shared, line);
            }
        }
        // mirrored outside the lock, so that a slow logd cannot hold snapshot() and clear()
        for (const auto &line: completed) {
            __android_log_write(ANDROID_LOG_DEBUG, kLogTag, line.c_str());
        }
    }
    return nullptr;
}

std::once_flag started;

void startCapture() {
    int fds[2];
    if (pipe(fds) != 0) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "cannot capture stderr: pipe() failed with errno %d", errno);
        return;
    }
    // a larger pipe keeps writers from blocking while the reader is busy; failure is harmless
    (void) fcntl(fds[1], F_SETPIPE_SZ, 1 << 20);
    const int originalStderr = dup(STDERR_FILENO);
    fflush(stderr);
    if (dup2(fds[1], STDERR_FILENO) < 0) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "cannot capture stderr: dup2() failed with errno %d", errno);
        if (originalStderr >= 0) {
            close(originalStderr);
        }
        close(fds[0]);
        close(fds[1]);
        return;
    }
    pthread_t thread;
    if (pthread_create(&thread, nullptr, readerMain,
                       reinterpret_cast<void *>(static_cast<intptr_t>(fds[0]))) != 0) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                            "cannot capture stderr: failed to start the reader thread");
        // put stderr back, otherwise writers would block once the pipe fills up
        if (originalStderr >= 0) {
            dup2(originalStderr, STDERR_FILENO);
            close(originalStderr);
        }
        close(fds[0]);
        close(fds[1]);
        return;
    }
    pthread_detach(thread);
    if (originalStderr >= 0) {
        close(originalStderr);
    }
    // fds[1] stays open on purpose: together with fd 2 it keeps the reader from seeing EOF
}

} // namespace

void start() {
    std::call_once(started, startCapture);
}

std::string snapshot() {
    Ring &shared = ring();
    std::lock_guard<std::mutex> lock(shared.mutex);
    std::string result;
    result.reserve(shared.bytes + shared.lines.size() + shared.pending.size() + 1);
    bool first = true;
    for (const auto &line: shared.lines) {
        if (!first) {
            result += '\n';
        }
        first = false;
        result += line;
    }
    // the newest line is reported even before its '\n' has arrived
    if (!shared.pending.empty()) {
        if (!first) {
            result += '\n';
        }
        result += shared.pending;
    }
    return result;
}

void clear() {
    Ring &shared = ring();
    std::lock_guard<std::mutex> lock(shared.mutex);
    shared.lines.clear();
    shared.bytes = 0;
    shared.pending.clear();
}

} // namespace stderrlog
