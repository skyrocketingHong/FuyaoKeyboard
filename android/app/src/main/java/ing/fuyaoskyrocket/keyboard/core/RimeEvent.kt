/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.lm.ModelPolicy
import ing.fuyaoskyrocket.keyboard.lm.TextModels

sealed class RimeEvent<T>(open val data: T) {

    abstract val eventType: EventType

    data class CandidateListEvent(override val data: Data, val predictionId: Long? = null) :
        RimeEvent<CandidateListEvent.Data>(data) {

        override val eventType = EventType.Candidate

        data class Data(val total: Int = -1, val candidates: Array<CandidateWord> = emptyArray()) {

            override fun toString(): String =
                "total=$total, candidates=[${candidates.joinToString(limit = 5)}]"

            override fun equals(other: Any?): Boolean {
                if (this === other) return true
                if (javaClass != other?.javaClass) return false

                other as Data

                if (total != other.total) return false
                if (!candidates.contentEquals(other.candidates)) return false

                return true
            }

            override fun hashCode(): Int {
                var result = total
                result = 31 * result + candidates.contentHashCode()
                return result
            }
        }
    }

    data class CommitStringEvent(override val data: Data) :
        RimeEvent<CommitStringEvent.Data>(data) {

        override val eventType = EventType.Commit

        data class Data(
            val text: String, val cursor: Int, val selectedSuggestion: Boolean,
            val target: LiteralTarget? = null, val last: Boolean = false,
            val modelEditor: ing.fuyaoskyrocket.keyboard.lm.ModelEditor? = null,
            val feedback: ing.fuyaoskyrocket.keyboard.lm.LearnFeedback? = null,
            val bindingTicket: Long = ModelPolicy.current,
            val conversion: Boolean = false
        ) {
            // Prediction can wait for a cold model. Learning requires a verified language at delivery.
            internal val boundEditor get() = modelEditor?.takeIf {
                !conversion && it.valid && it.bound && bindingTicket == ModelPolicy.current
            }
            internal val learningTicket get() = bindingTicket.takeIf {
                boundEditor != null && (feedback?.schema?.startsWith("native:") == true || TextModels.matchesLanguage())
            }

            override fun toString() = "CommitString(length=${text.length})"
        }
    }

    data class ClientPreeditEvent(override val data: FormattedText) :
        RimeEvent<FormattedText>(data) {

        override val eventType = EventType.ClientPreedit

        override fun toString(): String = "ClientPreeditEvent('$data', ${data.cursor})"
    }

    data class InputPanelEvent(override val data: Data) : RimeEvent<InputPanelEvent.Data>(data) {

        override val eventType = EventType.InputPanel

        data class Data(
            val preedit: FormattedText = FormattedText.Empty,
            val auxUp: FormattedText = FormattedText.Empty,
            val auxDown: FormattedText = FormattedText.Empty
        )
    }

    data class ReadyEvent(override val data: Unit = Unit) : RimeEvent<Unit>(data) {

        override val eventType = EventType.Ready

        override fun toString(): String = "ReadyEvent"
    }

    /** A literal editor key, delivered after any pending Rime commit. */
    data class EditorKeyEvent(override val data: Int) : RimeEvent<Int>(data) {
        override val eventType = EventType.EditorKey
    }

    data class KeyEvent(override val data: Data) : RimeEvent<KeyEvent.Data>(data) {

        override val eventType = EventType.Key

        data class Data(
            val sym: KeySym,
            val states: KeyStates,
            val unicode: Int,
            val up: Boolean,
            val timestamp: Int,
            val owner: ing.fuyaoskyrocket.keyboard.lm.ModelEditor? = null,
            val ticket: Long = ModelPolicy.current
        )
    }

    data class IMChangeEvent(override val data: InputMethodEntry) :
        RimeEvent<InputMethodEntry>(data) {
        override val eventType: EventType
            get() = EventType.Change
    }

    data class StatusAreaEvent(override val data: Data) : RimeEvent<StatusAreaEvent.Data>(data) {

        override val eventType = EventType.StatusArea

        data class Data(val actions: Array<Action>, val im: InputMethodEntry) {
            override fun equals(other: Any?): Boolean {
                if (this === other) return true
                if (javaClass != other?.javaClass) return false

                other as Data

                if (!actions.contentEquals(other.actions)) return false
                if (im != other.im) return false

                return true
            }

            override fun hashCode(): Int {
                var result = actions.contentHashCode()
                result = 31 * result + im.hashCode()
                return result
            }
        }
    }

    data class DeleteSurroundingEvent(override val data: Data) :
        RimeEvent<DeleteSurroundingEvent.Data>(data) {

        override val eventType = EventType.DeleteSurrounding

        data class Data(val before: Int, val after: Int)
    }

    data class PagedCandidateEvent(override val data: Data, val predictionId: Long? = null) :
        RimeEvent<PagedCandidateEvent.Data>(data) {

        override val eventType = EventType.PagedCandidate

        enum class LayoutHint {
            NotSet, Vertical, Horizontal;

            companion object {
                private val Types = entries.toTypedArray()
                fun of(value: Int) = Types[value]
            }
        }

        data class Data(
            val candidates: Array<CandidateWord>,
            val cursorIndex: Int,
            val layoutHint: LayoutHint,
            val hasPrev: Boolean,
            val hasNext: Boolean
        ) {
            companion object {
                @Suppress("BooleanLiteralArgument")
                val Empty = Data(emptyArray(), -1, LayoutHint.NotSet, false, false)
            }

            override fun equals(other: Any?): Boolean {
                if (this === other) return true
                if (javaClass != other?.javaClass) return false

                other as Data

                if (!candidates.contentEquals(other.candidates)) return false
                if (cursorIndex != other.cursorIndex) return false
                if (layoutHint != other.layoutHint) return false
                if (hasPrev != other.hasPrev) return false
                if (hasNext != other.hasNext) return false

                return true
            }

            override fun hashCode(): Int {
                var result = candidates.contentHashCode()
                result = 31 * result + cursorIndex
                result = 31 * result + layoutHint.hashCode()
                result = 31 * result + hasPrev.hashCode()
                result = 31 * result + hasNext.hashCode()
                return result
            }
        }
    }

    data class SwitchInputMethodEvent(override val data: Data) :
        RimeEvent<SwitchInputMethodEvent.Data>(data) {

        override val eventType: EventType
            get() = EventType.SwitchInputMethod

        /**
         * The reason why input method is switched to another.
         *
         * translated from
         * [fcitx/event.h](https://github.com/fcitx/fcitx5/blob/5.1.16/src/lib/fcitx/event.h#L41)
         */
        enum class Reason {
            Trigger, Deactivate, AltTrigger, Activate, Enumerate, GroupChange, CapabilityChanged, Other;

            companion object {
                private val Types = entries.toTypedArray()
                fun of(value: Int) = Types[value]
            }
        }

        data class Data(val reason: Reason, val oldInputMethod: String)
    }

    data class UnknownEvent(override val data: Array<Any>) : RimeEvent<Array<Any>>(data) {

        override val eventType = EventType.Unknown

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as UnknownEvent

            if (!data.contentEquals(other.data)) return false

            return true
        }

        override fun hashCode(): Int {
            return data.contentHashCode()
        }
    }

    enum class EventType {
        Candidate,
        Commit,
        ClientPreedit,
        InputPanel,
        Ready,
        Key,
        EditorKey,
        Change,
        StatusArea,
        DeleteSurrounding,
        PagedCandidate,
        SwitchInputMethod,
        Unknown
    }
}
