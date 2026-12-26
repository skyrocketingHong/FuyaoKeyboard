// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.text.InputType
import android.view.inputmethod.EditorInfo
import ing.fuyaoskyrocket.keyboard.core.*
import kotlinx.coroutines.flow.MutableStateFlow

private val verification = Regex("验证码|校验码|动态码|一次性|otp|one[ _-]?time|verification|security[ _-]?code|passcode|2fa|短信码", RegexOption.IGNORE_CASE)

// Earlier entries are stricter. A later EditorInfo callback may only narrow access.
internal enum class ModelAccess {
    Blocked, PredictionOnly, CommitOnly, Context;

    val personalized get() = this == CommitOnly || this == Context

    fun editor(readContext: () -> String?): ModelEditor? = when (this) {
        Blocked -> null
        PredictionOnly -> ModelEditor(personalized = false)
        CommitOnly -> ModelEditor()
        Context -> ModelEditor(beforeCursor = readContext)
    }
}

// Session diagnostic only. Do not keep a package name, field identifier or text.
internal val lastModelAccess = MutableStateFlow<ModelAccess?>(null)

internal fun modelAccess(info: EditorInfo, remote: Boolean) = modelAccess(
    info.inputType, info.imeOptions, CapabilityFlags.fromEditorInfo(info), remote,
    listOf(info.hintText, info.label, info.fieldName, info.privateImeOptions)
)

internal fun modelAccess(
    type: Int, options: Int, flags: CapabilityFlags, remote: Boolean, labels: List<CharSequence?>
): ModelAccess {
    if (RimeKeys.requiresDirectInput(flags) ||
        options and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0 ||
        labels.any { it != null && verification.containsMatchIn(it) }) return ModelAccess.Blocked

    // Never expand learning to unidentified editors or address fields.
    val kind = type and InputType.TYPE_MASK_CLASS
    if (type == InputType.TYPE_NULL) return if (remote) ModelAccess.CommitOnly else ModelAccess.PredictionOnly
    if (kind != InputType.TYPE_CLASS_TEXT) return ModelAccess.Blocked
    if (flags.has(CapabilityFlag.Email) || flags.has(CapabilityFlag.Url)) return ModelAccess.PredictionOnly

    // Editor completion and spell-check flags do not disable the keyboard's own
    // candidates. Use only confirmed commits when the client supplies suggestions.
    val clientSuggestions = InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    if (remote || options and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH ||
        type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_FILTER ||
        type and clientSuggestions != 0 || flags.has(CapabilityFlag.NoSpellCheck)) return ModelAccess.CommitOnly
    return ModelAccess.Context
}
