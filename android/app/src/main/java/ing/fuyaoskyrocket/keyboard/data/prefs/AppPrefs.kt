/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.data.prefs

import ing.fuyaoskyrocket.keyboard.input.keyboard.InputProfile
import ing.fuyaoskyrocket.keyboard.lm.InputMode
import ing.fuyaoskyrocket.keyboard.lm.InputModel

import ing.fuyaoskyrocket.keyboard.input.candidates.CandidateIndexStyle


import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.HapticEngine
import ing.fuyaoskyrocket.keyboard.data.InputFeedbacks.InputFeedbackMode
import ing.fuyaoskyrocket.keyboard.data.KeyHaptics
import ing.fuyaoskyrocket.keyboard.data.RichTapPreset
import ing.fuyaoskyrocket.keyboard.input.RemoteInputMode
import ing.fuyaoskyrocket.keyboard.input.bar.ToolbarAction
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.ExpandedCandidateStyle
import ing.fuyaoskyrocket.keyboard.input.candidates.floating.FloatingCandidatesMode
import ing.fuyaoskyrocket.keyboard.input.candidates.floating.FloatingCandidatesOrientation
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.HorizontalCandidateMode
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardHeightPercentBase
import ing.fuyaoskyrocket.keyboard.input.keyboard.defaultKeyboardHeightPercent
import ing.fuyaoskyrocket.keyboard.input.keyboard.LandscapeLayout
import ing.fuyaoskyrocket.keyboard.input.keyboard.LangSwitchBehavior
import ing.fuyaoskyrocket.keyboard.input.keyboard.SpaceLongPressBehavior
import ing.fuyaoskyrocket.keyboard.input.keyboard.SwipeSymbolDirection
import ing.fuyaoskyrocket.keyboard.input.picker.PickerWindow
import ing.fuyaoskyrocket.keyboard.input.popup.EmojiModifier
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditBackground
import ing.fuyaoskyrocket.keyboard.input.preedit.PreeditMode
import ing.fuyaoskyrocket.keyboard.utils.appContext

internal const val CRASH_LOG_KEY = "crash_log"

class AppPrefs(private val sharedPreferences: SharedPreferences) {

    inner class Internal : ManagedPreferenceInternal(sharedPreferences) {
        val firstRun = bool("first_run", true)
        internal val floatingX = float("floating_keyboard_x", .9f)
        internal val floatingY = float("floating_keyboard_y", .85f)
        val lastSymbolLayout = string("last_symbol_layout", PickerWindow.Key.Symbol.name)
        val lastPickerType = string("last_picker_type", PickerWindow.Key.Emoji.name)
        val verboseLog = bool("verbose_log", false)
        val modelLog = bool("input_model_log", false)
        val learningLog = bool("personal_learning_log", false)
        val trainingLog = bool("personal_training_log", false)
        val syncLog = bool("dictionary_sync_log", false)
        val liveLog = bool("live_log", true)
        val crashLog = bool(CRASH_LOG_KEY, true)
        val pid = int("pid", 0)
        val editorInfoInspector = bool("editor_info_inspector", false)
        val needNotifications = bool("need_notifications", true)
    }

    inner class Advanced : ManagedPreferenceCategory(R.string.advanced, sharedPreferences) {
        val remoteInputCompatibility = enumList(
            R.string.remote_input_compatibility, "remote_input_mode",
            if (sharedPreferences.getBoolean("remote_input_compatibility", false)) RemoteInputMode.Always
            else RemoteInputMode.Automatic
        )
        val ignoreSystemCursor = switch(R.string.ignore_sys_cursor, "ignore_system_cursor", false)
        val disableAnimation = switch(R.string.disable_animation, "disable_animation", false)
        val keyboardHeightPercentBase = enumList(
            R.string.keyboard_height_percent_base,
            "keyboard_height_percent_base",
            KeyboardHeightPercentBase.DisplayMetrics
        )
    }

    inner class Keyboard : ManagedPreferenceCategory(R.string.virtual_keyboard, sharedPreferences) {
        val hapticOnKeyPress =
            enumList(
                R.string.button_haptic_feedback,
                "haptic_on_keypress",
                InputFeedbackMode.FollowingSystem
            )
        val hapticOnKeyUp = switch(
            R.string.button_up_haptic_feedback,
            "haptic_on_keyup",
            false
        ) { hapticOnKeyPress.getValue() != InputFeedbackMode.Disabled }
        val hapticOnRepeat = switch(R.string.haptic_on_repeat, "haptic_on_repeat", false)

        val hapticEngine = list(R.string.haptic_engine, "haptic_engine", HapticEngine.Automatic,
            object : ManagedPreference.StringLikeCodec<HapticEngine> {
                override fun decode(raw: String) = HapticEngine.fromStored(raw)
            }, HapticEngine.entries, HapticEngine.entries.map { it.stringRes })

        private fun parameter(key: String, default: Int) =
            ManagedPreference.PInt(sharedPreferences, key, default).apply { register() }

        internal val customIntensity = ManagedPreference.PBool(sharedPreferences,
            "haptic_native_custom", false).apply { register() }
        internal val pressPercent = parameter("haptic_native_press_percent", 50)
        internal val holdPercent = parameter("haptic_native_hold_percent", 50)

        // Keep the old Android keys. Snapshot the formerly shared values for RichTap
        // before either editor can change them, including on a fresh installation.
        private inner class PulsePrefs(prefix: String) {
            val pressMs = parameter(prefix + "button_vibration_press_milliseconds", KeyHaptics.Light.pressMs)
            val holdMs = parameter(prefix + "button_vibration_long_press_milliseconds", KeyHaptics.Light.holdMs)
            val pressLevel = parameter(prefix + "button_vibration_press_amplitude", KeyHaptics.Light.pressAmplitude)
            val holdLevel = parameter(prefix + "button_vibration_long_press_amplitude", KeyHaptics.Light.holdAmplitude)
            val frequency = parameter(prefix + "haptic_frequency", KeyHaptics.Light.frequency)

            var value: KeyHaptics
                get() = KeyHaptics(pressMs.getValue(), pressLevel.getValue(), holdMs.getValue(),
                    holdLevel.getValue(), frequency.getValue()).bounded()
                set(value) = sharedPreferences.edit {
                    putInt(pressMs.key, value.pressMs)
                    putInt(pressLevel.key, value.pressAmplitude)
                    putInt(holdMs.key, value.holdMs)
                    putInt(holdLevel.key, value.holdAmplitude)
                    putInt(frequency.key, value.frequency)
                }
        }

        private val androidPulse = PulsePrefs("")
        private val richTapPulse = PulsePrefs("richtap_").apply {
            if (!sharedPreferences.contains(pressMs.key)) value = androidPulse.value
        }

        internal val richTapPreset = enumList(R.string.haptic_preset, "richtap_preset",
            RichTapPreset.matching(richTapPulse.value))

        internal var haptics: KeyHaptics
            get() = if (hapticEngine.getValue() == HapticEngine.RichTap)
                richTapPreset.getValue().tuning ?: richTapPulse.value
            else androidPulse.value
            set(value) {
                if (hapticEngine.getValue() == HapticEngine.RichTap) {
                    richTapPulse.value = value
                    richTapPreset.setValue(RichTapPreset.Custom)
                } else androidPulse.value = value
            }

        val soundOnKeyPress = enumList(
            R.string.button_sound,
            "sound_on_keypress",
            InputFeedbackMode.FollowingSystem
        )
        val soundOnKeyPressVolume = int(
            R.string.button_sound_volume,
            "button_sound_volume",
            0,
            0,
            100,
            "%",
            defaultLabel = R.string.system_default
        ) {
            soundOnKeyPress.getValue() != InputFeedbackMode.Disabled
        }
        val focusChangeResetKeyboard =
            switch(R.string.reset_keyboard_on_focus_change, "reset_keyboard_on_focus_change", true)
        val expandToolbarByDefault =
            switch(R.string.expand_toolbar_by_default, "expand_toolbar_by_default", true)
        val inputModel = list(R.string.lm_mode, "input_model", InputModel.Hybrid, InputModel,
            InputModel.entries, InputModel.entries.map { it.stringRes })
        val traditionalWanxiang = switch(R.string.wanxiang_enable, "traditional_wanxiang", true)
        internal fun saveInputMode(mode: InputMode) {
            sharedPreferences.edit {
                putString(inputModel.key, mode.model.name)
                putBoolean(traditionalWanxiang.key, mode.traditionalWanxiang)
            }
        }

        val lmDevice = enumList(R.string.lm_backend, "lm_device", ing.fuyaoskyrocket.keyboard.lm.ModelDevice.Auto)
        val lmContext = switch(R.string.lm_context, "lm_context", true)
        val lmCursor = switch(R.string.lm_cursor, "lm_cursor", true)
        val lmRight = switch(R.string.lm_right, "lm_right", true)
        val lmSentences = switch(R.string.lm_sentences, "lm_sentences", true)
        val lmCorrection = switch(R.string.lm_correction, "lm_correction", true)
        val lmNext = switch(R.string.lm_next, "lm_next", true)
        val lmPhrases = switch(R.string.lm_phrases, "lm_phrases", true)
        val lmMemory = switch(R.string.learn_memory, "lm_memory", true)
        val lmSpecial = switch(R.string.learn_special, "lm_special", false)
        val lmSentenceLearning = switch(R.string.learn_sentence, "lm_sentence_learning", false)
        val lmAssociation = switch(R.string.learn_association, "lm_association", true)
        val useImported = switch(R.string.native_dictionary_use, "native_history_candidates", true,
            R.string.native_dictionary_use_hint)
        val lmRecall = switch(R.string.learn_recall, "lm_recall", true)
        val lmKeyLearning = switch(R.string.learn_keys, "lm_keys", false)
        val lmTrain = switch(R.string.lm_incremental, "lm_incremental", true)
        val lmAutoWords = switch(R.string.learn_memory, "lm_auto_words", true)
        val lmLearning = switch(R.string.lm_learning, "lm_learning", false, R.string.lm_learning_note)
        val automaticConversions = switch(R.string.convert_automatic, "automatic_conversions", true, R.string.convert_note)
        val inlineSuggestions = switch(R.string.inline_suggestions, "inline_suggestions", true)
        val toolbarNumRowOnPassword =
            switch(R.string.toolbar_num_row_on_password, "toolbar_num_row_on_password", true)
        val popupOnKeyPress = switch(R.string.popup_on_key_press, "popup_on_key_press", true, R.string.popup_preview_summary)
        val keepLettersUppercase = switch(
            R.string.keep_keyboard_letters_uppercase,
            "keep_keyboard_letters_uppercase",
            false
        )

        internal val schemaProfiles = ManagedPreference.PStringLike(
            sharedPreferences, "schema_profiles", emptyMap(), InputProfile
        ).apply { register() }

        internal val modelExclusions = ManagedPreference.PStringLike(
            sharedPreferences, "lm_exclusions", emptyMap(), InputProfile
        ).apply { register() }

        val customDock = switch(R.string.keyboard_dock, "keyboard_custom_dock", true)
        val dockIconSize = int(R.string.dock_icon_size, "dock_icon_size", 27, 16, 32, "dp") { customDock.getValue() }
        val dockSide = int(R.string.dock_side, "dock_side", 12, 0, 72, "dp") { customDock.getValue() }
        val dockHeight = twinInt(R.string.dock_height, R.string.portrait, "dock_height", 48,
            R.string.landscape, "dock_height_landscape", 44, 44, 80, "dp") { customDock.getValue() }
        val gridWidth = int(R.string.picker_cell_width, "picker_cell_width", 44, 44, 72, "dp")
        val gridRows = twinInt(R.string.picker_rows, R.string.portrait, "picker_rows", 4,
            R.string.landscape, "picker_rows_landscape", 3, 2, 6)
        val richThreshold = int(R.string.rich_swipe_distance, "rich_swipe_distance", 18, 8, 48, "dp") {
            swipeSymbolDirection.getValue() == SwipeSymbolDirection.FuyaoKey
        }
        val symbolThreshold = int(R.string.symbol_swipe_distance, "symbol_swipe_distance", 36, 8, 64, "dp") {
            swipeSymbolDirection.getValue() in listOf(SwipeSymbolDirection.Up, SwipeSymbolDirection.Down)
        }
        val cursorThreshold = int(R.string.cursor_swipe_distance, "cursor_swipe_distance", 10, 4, 32, "dp")
        val swipeDeleteByWord = switch(
            R.string.swipe_delete_by_word, "swipe_delete_by_word", true, R.string.swipe_delete_by_word_summary
        )
        val toolbarInset = int(R.string.toolbar_inset, "toolbar_inset", 0, 0, 72, "dp")
        val candidateInset = int(R.string.candidate_inset, "candidate_inset", 0, 0, 72, "dp")
        val barHeight = int(R.string.keyboard_bar_height, "keyboard_bar_height", 40, 36, 64, "dp")
        val toolbarSlotWidth = int(R.string.toolbar_slot_width, "toolbar_slot_width", 44, 44, 64, "dp")
        val toolbarIconSize = parameter("toolbar_icon_size", 24)
        internal val toolbarActions = ManagedPreference.PStringLike(
            sharedPreferences, "toolbar_actions",
            ToolbarAction.initialActions(sharedPreferences.all["show_voice_input_button"] as? Boolean),
            ToolbarAction
        ).apply { register() }
        internal val toolbarAlternateIcons = ManagedPreference.PStringLike(
            sharedPreferences, "toolbar_alternate_icons", emptyList(), ToolbarAction
        ).apply { register() }

        val expandKeypressArea =
            switch(R.string.expand_keypress_area, "expand_keypress_area", false)
        val swipeSymbolDirection = enumList(
            R.string.swipe_symbol_behavior,
            "swipe_symbol_behavior",
            SwipeSymbolDirection.FuyaoKey
        )
        val longPressDelay = int(
            R.string.keyboard_long_press_delay,
            "keyboard_long_press_delay",
            300,
            100,
            700,
            "ms",
            10
        )
        val spaceKeyLongPressBehavior = enumList(
            R.string.space_long_press_behavior,
            "space_long_press_behavior",
            SpaceLongPressBehavior.Dictate
        )
        val spaceSwipeMoveCursor =
            switch(R.string.space_swipe_move_cursor, "space_swipe_move_cursor", true)
        val showLangSwitchKey = switch(R.string.show_lang_switch_key, "show_lang_switch_key", true)
        val langSwitchKeyBehavior = enumList(
            R.string.lang_switch_key_behavior,
            "lang_switch_key_behavior",
            LangSwitchBehavior.ToggleActivate
        ) { showLangSwitchKey.getValue() }

        val useSystemFont = switch(R.string.use_system_font, "use_system_font", false)
        val keyLabelPercent = int(R.string.key_label_scale, "key_label_scale", 100, 60, 160, "%")

        val keyHintPercent = int(R.string.key_hint_scale, "key_hint_scale", 100, 60, 150, "%")
        val softCandidateFontSize = int(R.string.soft_candidate_font_size, "soft_candidate_font_size", 18, 12, 28, "dp")
        val candidateSidePadding = int(R.string.candidate_side_padding, "candidate_side_padding", 10, 2, 20, "dp")
        val candidateCorner = int(R.string.candidate_corner, "candidate_corner", 10, 0, 20, "dp")
        val candidateRowHeight = int(R.string.candidate_row_height, "candidate_row_height", 42, 36, 64, "dp")
        val showCandidateIndex = switch(R.string.show_candidate_index, "show_candidate_index", false)
        val candidateIndexFontSize = int(R.string.candidate_index_font_size, "candidate_index_font_size", 11, 8, 18, "dp") {
            showCandidateIndex.getValue()
        }
        val candidateIndexStyle = enumList(R.string.candidate_index_style, "candidate_index_style", CandidateIndexStyle.Plain)
        val candidateIndexGap = int(R.string.candidate_index_gap, "candidate_index_gap", 3, 0, 12, "dp")
        val candidateIndexOffset = int(R.string.candidate_index_offset, "candidate_index_offset", 0, -9, 9, "dp")
        val candidateIndexOpacity = int(R.string.candidate_index_opacity, "candidate_index_opacity", 58, 35, 100, "%")
        val pickerItemScale = int(R.string.picker_item_scale, "picker_item_scale", 100, 70, 140, "%")
        val labelScale get() = keyLabelPercent.getValue().coerceIn(60, 160) / 100f
        val hintScale get() = keyHintPercent.getValue().coerceIn(60, 150) / 100f
        val pickerScale get() = pickerItemScale.getValue().coerceIn(70, 140) / 100f

        internal val landscapeLayout = enumList(R.string.landscape_layout, "landscape_layout", LandscapeLayout.Full)
        internal val floatingWidth = int(R.string.floating_width, "floating_keyboard_width", 360, 280, 520, "dp") {
            landscapeLayout.getValue() == LandscapeLayout.Floating
        }
        val keyboardHeightPercent = parameter("keyboard_height_percent", defaultKeyboardHeightPercent(false))
        val keyboardHeightPercentLandscape = parameter("keyboard_height_percent_landscape", defaultKeyboardHeightPercent(true))
        val keyboardSidePadding = parameter("keyboard_side_padding", 0)
        val keyboardSidePaddingLandscape = parameter("keyboard_side_padding_landscape", 0)
        val keyboardBottomPadding = parameter("keyboard_bottom_padding", 0)
        val keyboardBottomPaddingLandscape = parameter("keyboard_bottom_padding_landscape", 0)
        // The legacy flag only applied to portrait. Keep its key and inverted meaning on disk.
        val ignoreSystemWindowInsets = ManagedPreference.PBool(
            sharedPreferences, "ignore_system_window_insets", false
        ).apply { register() }
        val ignoreSystemWindowInsetsLandscape = ManagedPreference.PBool(
            sharedPreferences, "ignore_system_window_insets_landscape", false
        ).apply { register() }
        val bottomInsetOffset = parameter("bottom_inset_offset", 0)
        val bottomInsetOffsetLandscape = parameter("bottom_inset_offset_landscape", 0)

        val horizontalCandidateStyle = enumList(
            R.string.horizontal_candidate_style,
            "horizontal_candidate_style",
            HorizontalCandidateMode.AutoFillWidth
        )
        val expandedCandidateStyle = enumList(
            R.string.expanded_candidate_style,
            "expanded_candidate_style",
            ExpandedCandidateStyle.Grid
        )

        val expandedCandidateGridSpanCount: ManagedPreference.PInt
        val expandedCandidateGridSpanCountLandscape: ManagedPreference.PInt

        init {
            val (primary, secondary) = twinInt(
                R.string.expanded_candidate_grid_span_count,
                R.string.portrait,
                "expanded_candidate_grid_span_count_portrait",
                6,
                R.string.landscape,
                "expanded_candidate_grid_span_count_landscape",
                8,
                4,
                12,
            )
            expandedCandidateGridSpanCount = primary
            expandedCandidateGridSpanCountLandscape = secondary
        }

        val preeditMode = enumList(R.string.preedit_mode, "preedit_mode", PreeditMode.Floating)
        val preeditBlurRadius = parameter("preedit_blur_radius", 24)
        val preeditBackground = enumList(R.string.preedit_background, "preedit_background", PreeditBackground.Theme)
        // Until edited, use the current popup material's transparency.
        val preeditTransparency = parameter("preedit_transparency", -1)
        val preeditRadius = parameter("preedit_radius", 18)
        val preeditFontSize = parameter("preedit_font_size", 16)
        val preeditInset = parameter("preedit_inset", 8)
        val preeditHorizontalPadding = parameter("preedit_horizontal_padding", 14)
        val preeditVerticalPadding = parameter("preedit_vertical_padding", 8)
    }

    inner class Candidates :
        ManagedPreferenceCategory(R.string.candidates_window, sharedPreferences) {
        val mode = enumList(
            R.string.show_candidates_window,
            "show_candidates_window",
            FloatingCandidatesMode.InputDevice
        )

        val orientation = enumList(
            R.string.candidates_orientation,
            "candidates_window_orientation",
            FloatingCandidatesOrientation.Automatic
        )

        val windowMinWidth = int(
            R.string.candidates_window_min_width,
            "candidates_window_min_width",
            0,
            0,
            640,
            "dp",
            10
        )

        val windowPadding =
            int(R.string.candidates_window_padding, "candidates_window_padding", 4, 0, 32, "dp")

        val fontSize =
            int(R.string.candidates_font_size, "candidates_window_font_size", 20, 4, 64, "sp")

        val windowRadius =
            int(R.string.candidates_window_radius, "candidates_window_radius", 0, 0, 48, "dp")

        val itemPaddingVertical: ManagedPreference.PInt
        val itemPaddingHorizontal: ManagedPreference.PInt

        init {
            val (primary, secondary) = twinInt(
                R.string.candidates_padding,
                R.string.vertical,
                "candidates_item_padding_vertical",
                2,
                R.string.horizontal,
                "candidates_item_padding_horizontal",
                3,
                0,
                64,
                "dp"
            )
            itemPaddingVertical = primary
            itemPaddingHorizontal = secondary
        }
    }

    inner class Clipboard : ManagedPreferenceCategory(R.string.clipboard, sharedPreferences) {
        val clipboardListening = switch(R.string.clipboard_listening, "clipboard_enable", true)
        val clipboardHistoryLimit = int(
            R.string.clipboard_limit,
            "clipboard_limit",
            10,
        ) { clipboardListening.getValue() }
        val clipboardSuggestion = switch(
            R.string.clipboard_suggestion, "clipboard_suggestion", true
        ) { clipboardListening.getValue() }
        // Keep the original preference key for upgrades and rollback.
        val clipboardSegmentation = switch(
            R.string.clipboard_segmentation, "clipboard_extract_numbers", true
        ) { clipboardListening.getValue() }
        val clipboardItemTimeout = int(
            R.string.clipboard_suggestion_timeout,
            "clipboard_item_timeout",
            30,
            -1,
            Int.MAX_VALUE,
            "s"
        ) { clipboardListening.getValue() && clipboardSuggestion.getValue() }
        val clipboardReturnAfterPaste = switch(
            R.string.clipboard_return_after_paste, "clipboard_return_after_paste", false
        ) { clipboardListening.getValue() }
        val clipboardMaskSensitive = switch(
            R.string.clipboard_mask_sensitive, "clipboard_mask_sensitive", true
        ) { clipboardListening.getValue() }
    }

    inner class Symbols : ManagedPreferenceCategory(R.string.emoji_and_symbols, sharedPreferences) {
        val hideUnsupportedEmojis = switch(
            R.string.hide_unsupported_emojis,
            "hide_unsupported_emojis",
            true
        )

        val defaultEmojiSkinTone = enumList(
            R.string.default_emoji_skin_tone,
            "default_emoji_skin_tone",
            EmojiModifier.SkinTone.Default,
        )
    }

    private val providers = mutableListOf<ManagedPreferenceProvider>()

    fun <T : ManagedPreferenceProvider> registerProvider(
        providerF: (SharedPreferences) -> T
    ): T {
        val provider = providerF(sharedPreferences)
        providers.add(provider)
        return provider
    }

    private fun <T : ManagedPreferenceProvider> T.register() = this.apply {
        registerProvider { this }
    }

    val internal = Internal().register()
    val keyboard = Keyboard().register()
    internal val voice = ing.fuyaoskyrocket.keyboard.input.voice.VoicePreferences(sharedPreferences).register()
    val candidates = Candidates().register()
    val clipboard = Clipboard().register()
    val symbols = Symbols().register()
    val advanced = Advanced().register()

    @Keep
    private val onSharedPreferenceChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null) return@OnSharedPreferenceChangeListener
            providers.forEach {
                it.fireChange(key)
            }
        }

    @RequiresApi(Build.VERSION_CODES.N)
    fun syncToDeviceEncryptedStorage() {
        val ctx = appContext.createDeviceProtectedStorageContext()
        val sp = ctx.getSharedPreferences("${ctx.packageName}_preferences", android.content.Context.MODE_PRIVATE)
        sp.edit {
            listOf(
                internal.verboseLog,
                internal.editorInfoInspector,
                advanced.remoteInputCompatibility,
                advanced.ignoreSystemCursor,
                advanced.keyboardHeightPercentBase,
                advanced.disableAnimation
            ).forEach {
                it.putValueTo(this@edit)
            }
            listOf(
                keyboard,
                candidates,
                clipboard
            ).forEach { category ->
                category.managedPreferences.forEach {
                    it.value.putValueTo(this@edit)
                }
            }
        }
    }

    companion object {
        private var instance: AppPrefs? = null

        /**
         * MUST call before use
         */
        fun init(sharedPreferences: SharedPreferences) {
            if (instance != null)
                return
            // Both legacy actions cycle between the only two remaining modes.
            for (key in listOf("lang_switch_key_behavior", "space_long_press_behavior")) {
                if (sharedPreferences.all[key] == "Enumerate") {
                    sharedPreferences.edit { putString(key, "ToggleActivate") }
                }
            }
            // Preserve an explicit opt-out on upgrade. Future learning changes are independent.
            if (!sharedPreferences.contains("native_history_candidates")) {
                val enabled = sharedPreferences.getBoolean("lm_learning", true) &&
                    sharedPreferences.getBoolean("lm_recall", true)
                sharedPreferences.edit { putBoolean("native_history_candidates", enabled) }
            }
            instance = AppPrefs(sharedPreferences)
            sharedPreferences.registerOnSharedPreferenceChangeListener(getInstance().onSharedPreferenceChangeListener)
        }

        fun getInstance() = instance!!
    }
}
