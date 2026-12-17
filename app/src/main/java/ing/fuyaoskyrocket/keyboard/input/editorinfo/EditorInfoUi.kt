/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.input.editorinfo

import android.content.Context
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import android.widget.TableLayout
import android.widget.TableRow
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapInHorizontalScrollView
import splitties.views.dsl.core.wrapInScrollView
import splitties.views.setPaddingDp

class EditorInfoUi(override val ctx: Context, private val theme: Theme, titleInsetPx: Int) : Ui {

    private fun createTextView(str: String) = textView {
        applyKeyboardFont()
        text = str
        setPaddingDp(3)
        setTextColor(theme.keyTextColor)
    }

    private fun TableLayout.addRow(label: String, value: String) {
        addView(view(::TableRow) {
            addView(createTextView(label))
            addView(createTextView(value))
        })
    }

    val table = view(::TableLayout) {
        isStretchAllColumns = true
    }

    override val root = table
        .wrapInHorizontalScrollView()
        .wrapInScrollView {
            keyboardScrollEdge(titleInsetPx)
            isFillViewport = true
        }

    fun setValues(values: Map<String, String>) {
        table.apply {
            removeAllViews()
            values.forEach { (k, v) ->
                addRow(k, v)
            }
        }
    }
}
