/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
#ifndef FCITX5_ANDROID_FCITXINSTANCE_H
#define FCITX5_ANDROID_FCITXINSTANCE_H

#include <string>

namespace fcitx {
class AddonInstance;
}

// Returns the addon instance, loading it on demand when `load` is true, or nullptr.
fcitx::AddonInstance *fcitxAndroidAddon(const std::string &name, bool load);

// Suppresses the addon's maintenance shortcuts during a managed update.
void fcitxAndroidSetRimeWorkspaceBusy(bool busy);

#endif // FCITX5_ANDROID_FCITXINSTANCE_H
