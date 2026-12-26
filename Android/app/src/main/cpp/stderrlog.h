/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
#ifndef FCITX5_ANDROID_STDERRLOG_H
#define FCITX5_ANDROID_STDERRLOG_H

#include <string>

/**
 * Captures native stderr (fd 2), where librime logs through glog.
 *
 * Once started, fd 2 is the write end of a pipe that a reader thread keeps
 * draining. Completed lines are kept in a bounded buffer and mirrored to logcat.
 */
namespace stderrlog {
// Idempotent. Redirects fd 2 into a pipe drained by a reader thread.
void start();
// Captured lines joined with '\n' (oldest first). May be called from any thread.
std::string snapshot();
// Forgets everything captured so far.
void clear();
} // namespace stderrlog

#endif // FCITX5_ANDROID_STDERRLOG_H
