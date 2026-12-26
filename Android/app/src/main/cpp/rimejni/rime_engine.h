/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
#pragma once

#include <rime_api.h>

#include <string>

#include "../rime/deployment_outcome.h"

// Every entry point except the deployment notification runs on the serial input dispatcher.
namespace fuyao {

RimeApi *api();
bool start(std::string userDir, std::string sharedDir, bool verbose, bool full);
void stop();
void setLogRule(bool verbose);
void deploy(bool full);
void sync();
void clearOutcome();
RimeDeploymentOutcome outcome();
RimeSessionId session();
void releaseSession();
void setClient(std::string packageName);

} // namespace fuyao
