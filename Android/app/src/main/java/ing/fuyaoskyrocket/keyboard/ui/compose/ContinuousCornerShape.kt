/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.compose

import android.graphics.Path
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import ing.fuyaoskyrocket.keyboard.utils.addContinuousRoundRect

/** Shares the keyboard's outline while preserving Material's size, copy and RTL semantics. */
@Immutable
class ContinuousCornerShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {
    constructor(radius: Dp) : this(CornerSize(radius), CornerSize(radius), CornerSize(radius), CornerSize(radius))

    override fun createOutline(
        size: Size, topStart: Float, topEnd: Float, bottomEnd: Float, bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        val path = Path()
        if (layoutDirection == LayoutDirection.Ltr) {
            path.addContinuousRoundRect(0f, 0f, size.width, size.height, topStart, topEnd, bottomEnd, bottomStart)
        } else {
            path.addContinuousRoundRect(0f, 0f, size.width, size.height, topEnd, topStart, bottomStart, bottomEnd)
        }
        return Outline.Generic(path.asComposePath())
    }

    override fun copy(
        topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize,
    ) = ContinuousCornerShape(topStart, topEnd, bottomEnd, bottomStart)

    override fun equals(other: Any?) = other is ContinuousCornerShape &&
        topStart == other.topStart && topEnd == other.topEnd &&
        bottomStart == other.bottomStart && bottomEnd == other.bottomEnd

    override fun hashCode() = (((topStart.hashCode() * 31 + topEnd.hashCode()) * 31 +
        bottomStart.hashCode()) * 31 + bottomEnd.hashCode())
}

internal fun CornerBasedShape.continuous() = ContinuousCornerShape(topStart, topEnd, bottomEnd, bottomStart)
