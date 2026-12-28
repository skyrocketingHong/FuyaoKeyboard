/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.editorinfo

import android.content.ClipData
import android.view.View
import androidx.core.view.updatePadding
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.KeyboardService
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.utils.clipboardManager
import ing.fuyaoskyrocket.keyboard.utils.toast
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams

class EditorInfoWindow : InputWindow.ExtendedInputWindow<EditorInfoWindow>(scrollsUnderTitle = true, scrollsUnderDock = true) {

    private val service: KeyboardService by manager.inputMethodService()
    private val theme by manager.theme()

    private var propertyMap = mapOf<String, String>()

    private fun buildMarkdownString() = buildString {
        append("# EditorInfo Inspector\n\n")
        append("|Property|Value|\n|:-|:-|\n")
        propertyMap.forEach { (k, v) ->
            append("|$k|")
            append(v.replace("\n", "<br>"))
            append("|\n")
        }
    }

    private val ui by lazy {
        EditorInfoUi(context, theme, titleInsetPx)
    }

    override val title by lazy {
        context.getString(R.string.editor_info_inspector)
    }

    private val copyButton by lazy {
        ToolButton(context, R.drawable.ic_ms_content_copy, theme).apply {
            setOnClickListener {
                val clipData = ClipData.newPlainText("", buildMarkdownString())
                context.clipboardManager.setPrimaryClip(clipData)
                context.toast(R.string.done)
            }
        }
    }

    private val barExtension by lazy {
        context.horizontalLayout {
            add(copyButton, lParams(dp(40), dp(40)))
        }
    }

    override fun onDockInsetChanged(root: View, inset: Int) = root.updatePadding(bottom = inset)

    override fun onCreateView() = ui.root

    override fun onCreateBarExtension() = barExtension

    override fun onAttached() {
        propertyMap = EditorInfoParser.parse(service.currentInputEditorInfo)
        ui.setValues(propertyMap)
    }

    override fun onDetached() {}
}
