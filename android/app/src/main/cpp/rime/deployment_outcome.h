/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

#ifndef FUYAOKEYBOARD_DEPLOYMENT_OUTCOME_H
#define FUYAOKEYBOARD_DEPLOYMENT_OUTCOME_H

// The order matches RimeDeploymentOutcome in Kotlin.
enum class RimeDeploymentOutcome : int {
    Pending,
    Success,
    NoChanges,
    Failed,
};

#endif
