/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
#ifndef FCITX5_ANDROID_ANDROIDKEYBOARD_H
#define FCITX5_ANDROID_ANDROIDKEYBOARD_H

#include <fcitx/addonfactory.h>
#include <fcitx/inputmethodengine.h>

namespace fcitx {

class AndroidKeyboardEngine final : public InputMethodEngine {
public:
    std::vector<InputMethodEntry> listInputMethods() override;
    void keyEvent(const InputMethodEntry &, KeyEvent &) override;
};

class AndroidKeyboardEngineFactory : public AddonFactory {
public:
    AddonInstance *create(AddonManager *) override {
        return new AndroidKeyboardEngine;
    }
};

} // namespace fcitx

#endif // FCITX5_ANDROID_ANDROIDKEYBOARD_H
