// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.profiles

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.ui.compose.NoteText
import ing.fuyaoskyrocket.ui.component.*

private val inputLanguages = listOf(
    "zh-Hans-CN", "zh-Hans-SG", "zh-Hant-TW", "zh-Hant-HK", "yue-Hant-HK", "yue-Hans-CN",
    "ja-JP", "en-US", "en-GB", "ko-KR", "fr-FR", "de-DE", "es-ES", "ru-RU", "und"
)

@Composable
internal fun KeyboardProfile.bindingSummary(includeLanguage: Boolean = true): String {
    val layoutName = stringResource(if (layout == "nine") R.string.binding_nine else R.string.profile_qwerty)
    val methodName = if (native) stringResource(methodLabel(method)) else null
    return listOfNotNull(engineLabel(), methodName?.takeUnless { it == name },
        if (includeLanguage) languageName(language) else null, layoutName)
        .distinct().joinToString(" / ")
}

@Composable
internal fun ProfileBindings(item: KeyboardProfile, change: ((KeyboardProfile) -> KeyboardProfile) -> Unit) {
    var editing by rememberSaveable(item.id) { mutableStateOf(false) }
    val options = (inputLanguages + item.language).distinct().map {
        AppPreferenceOption(it, languageName(it), it)
    } + AppPreferenceOption("", stringResource(R.string.binding_custom_tag))
    FuyaoChoicePreference(title = stringResource(R.string.profiles_language), selected = item.language,
        options = options, optionLeading = { tag ->
            if (tag.isNotEmpty()) FuyaoLocaleBadge(tag, preferRegion = true, showRegionFlags = true)
            else AppSymbolIcon(AppSymbol.Add, null)
        }, onSelected = { tag, _ ->
            if (tag.isEmpty()) editing = true else change { it.copy(language = tag) }
        })
    FuyaoChoicePreference(title = stringResource(R.string.profiles_layout), selected = item.layout,
        options = listOf(AppPreferenceOption("qwerty", stringResource(R.string.profile_qwerty)),
            AppPreferenceOption("nine", stringResource(R.string.binding_nine))),
        onSelected = { layout, _ -> change { it.copy(layout = layout) } })
    if (item.layout == "nine") NoteText(stringResource(if (item.usesDigitKeys)
        R.string.binding_digit_hint else R.string.binding_letters_hint))
    if (editing) {
        val field = rememberTextFieldState(item.language.takeUnless { it == "und" }.orEmpty())
        val tag = inputLanguageTag(field.text.toString())
        FuyaoDialog(show = true, title = stringResource(R.string.binding_custom_tag),
            onDismissRequest = { editing = false }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FuyaoTextField(state = field, label = stringResource(R.string.binding_tag),
                    modifier = Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine)
                NoteText(if (tag == null) stringResource(R.string.binding_tag_example)
                    else languageName(tag) + " / " + tag)
                DialogButtons(stringResource(R.string.save), tag != null, { editing = false }) {
                    if (tag != null) {
                        change { it.copy(language = tag) }
                        editing = false
                    }
                }
            }
        }
    }
}
