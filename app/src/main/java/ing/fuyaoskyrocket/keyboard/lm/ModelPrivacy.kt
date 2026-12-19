// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.text.InputType
import android.view.inputmethod.EditorInfo
import ing.fuyaoskyrocket.keyboard.core.*

private val verification = Regex("验证码|校验码|动态码|一次性|otp|one[ _-]?time|verification|security[ _-]?code|passcode|2fa|短信码", RegexOption.IGNORE_CASE)

internal fun allowsLanguageModel(info: EditorInfo): Boolean {
    val flags = CapabilityFlags.fromEditorInfo(info)
    return info.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
        !RimeKeys.requiresDirectInput(flags) && !flags.has(CapabilityFlag.NoSpellCheck) &&
        !flags.has(CapabilityFlag.Email) && !flags.has(CapabilityFlag.Url) &&
        listOf(info.hintText, info.label, info.fieldName, info.privateImeOptions).none {
            it != null && verification.containsMatchIn(it)
        }
}
