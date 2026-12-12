/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
#include <fcitx-utils/i18n.h>

#include "androidkeyboard.h"

namespace fcitx {

std::vector<InputMethodEntry> AndroidKeyboardEngine::listInputMethods() {
    std::vector<InputMethodEntry> methods;
    methods.emplace_back("keyboard-us", _("English"), "en", "androidkeyboard");
    methods.back().setLabel("En").setIcon("input-keyboard");
    return methods;
}

void AndroidKeyboardEngine::keyEvent(const InputMethodEntry &, KeyEvent &) {
    // AndroidFrontend forwards unhandled keys to the editor.
}

} // namespace fcitx

FCITX_ADDON_FACTORY(fcitx::AndroidKeyboardEngineFactory)
