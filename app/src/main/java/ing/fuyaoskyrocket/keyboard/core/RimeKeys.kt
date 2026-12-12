/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.core

/** librime uses X11 keysyms and the IBus release mask. Keep Android-only flags local. */
internal object RimeKeys {
    private const val Modifiers = 0x4f // Shift, Lock, Control, Mod1 and Super
    private const val Release = 1 shl 30
    private const val Unicode = 0x01000000

    fun requiresDirectInput(flags: CapabilityFlags) =
        flags.has(CapabilityFlag.Password) || flags.has(CapabilityFlag.Disable) ||
                flags.has(CapabilityFlag.Alpha) || flags.has(CapabilityFlag.Number) ||
                flags.has(CapabilityFlag.Dialable) || flags.has(CapabilityFlag.Date) ||
                flags.has(CapabilityFlag.Time) || flags.has(CapabilityFlag.Sensitive)

    fun modifiers(states: KeyStates, up: Boolean): Int {
        var mask = states.toInt() and Modifiers
        if (states.meta || states.has(KeyState.Super)) mask = mask or KeyState.Super2.state.toInt()
        return if (up) mask or Release else mask
    }

    fun symbol(point: Int): KeySym = KeySym(if (point <= 0xff) point else Unicode or point)

    fun unicode(sym: KeySym): Int = when (val key = sym.sym) {
        in 0x20..0x7e, in 0xa0..0xff -> key
        // Numpad keys are X11 symbols. Their raw values overlap fullwidth punctuation.
        in 0xffaa..0xffb9 -> key - 0xffaa + '*'.code
        0xffbd -> '='.code
        0xff80 -> ' '.code
        in Unicode..(Unicode + 0x10ffff) -> key xor Unicode
        else -> 0
    }
}
