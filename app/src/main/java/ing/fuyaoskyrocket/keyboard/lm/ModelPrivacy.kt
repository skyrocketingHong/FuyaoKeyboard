// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.text.InputType
import android.view.inputmethod.EditorInfo
import ing.fuyaoskyrocket.keyboard.core.*
import kotlinx.coroutines.flow.MutableStateFlow

private val verification = Regex("验证码|校验码|动态码|一次性|otp|one[ _-]?time|verification|security[ _-]?code|passcode|2fa|短信码", RegexOption.IGNORE_CASE)

// Earlier entries are stricter. A later EditorInfo callback may only narrow access.
internal enum class ModelAccess { Blocked, LearningOnly, CommitOnly, Context }

// Session diagnostic only. Do not keep a package name, field identifier or text.
internal val lastModelAccess = MutableStateFlow<ModelAccess?>(null)

internal fun modelAccess(info: EditorInfo, remote: Boolean) = modelAccess(
    info.inputType, info.imeOptions, CapabilityFlags.fromEditorInfo(info), remote,
    listOf(info.hintText, info.label, info.fieldName, info.privateImeOptions)
)

internal fun modelAccess(
    type: Int, options: Int, flags: CapabilityFlags, remote: Boolean, labels: List<CharSequence?>
): ModelAccess {
    if (RimeKeys.requiresDirectInput(flags) || flags.has(CapabilityFlag.Email) || flags.has(CapabilityFlag.Url) ||
        options and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0 ||
        labels.any { it != null && verification.containsMatchIn(it) }) return ModelAccess.Blocked
    val kind = type and InputType.TYPE_MASK_CLASS
    if (kind != InputType.TYPE_CLASS_TEXT && !(remote && type == InputType.TYPE_NULL)) return ModelAccess.Blocked
    if (type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0) return ModelAccess.LearningOnly
    if (remote || options and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH ||
        type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_FILTER) return ModelAccess.CommitOnly
    if (flags.has(CapabilityFlag.NoSpellCheck)) return ModelAccess.LearningOnly
    return ModelAccess.Context
}
