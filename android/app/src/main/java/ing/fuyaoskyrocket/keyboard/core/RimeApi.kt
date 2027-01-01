/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.core

import ing.fuyaoskyrocket.keyboard.rime.RimeMenuSwitch
import ing.fuyaoskyrocket.keyboard.lm.ModelEditor

import kotlinx.coroutines.flow.SharedFlow
import ing.fuyaoskyrocket.keyboard.rime.RimeConfigLeaf
import ing.fuyaoskyrocket.keyboard.rime.RimeDirectories
import ing.fuyaoskyrocket.keyboard.rime.RimeSchemaInfo
import java.io.File

/** Shared Rime interface for the IME and settings, serialized by the engine dispatcher. */
interface RimeApi {

    val eventFlow: SharedFlow<RimeEvent<*>>

    val isReady: Boolean

    val inputMethodEntryCached: InputMethodEntry

    /** The editor's actual schema is retained while its keys are in ASCII mode. */
    val activeSchemaCached: InputMethodEntry?

    val statusAreaActionsCached: Array<Action>

    val clientPreeditCached: FormattedText

    val inputPanelCached: RimeEvent.InputPanelEvent.Data

    suspend fun setLogRule(verbose: Boolean)

    suspend fun save()

    suspend fun reloadConfig()

    suspend fun sendKey(key: String, states: UInt = 0u, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun sendKey(c: Char, states: UInt = 0u, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun sendKey(sym: Int, states: UInt = 0u, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun sendKey(sym: KeySym, states: KeyStates, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun commitLiteral(text: String, target: LiteralTarget? = null)
    suspend fun sendEditorKey(keyCode: Int)
    suspend fun refreshModel()
    suspend fun setModelEditor(editor: ModelEditor?)
    suspend fun predictAtCursor(editor: ModelEditor)
    suspend fun dismissPrediction(id: Long)
    suspend fun modelDelivered(editor: ModelEditor, text: String)
    suspend fun select(idx: Int, expected: String? = null): Boolean
    /** Gestures select relative to the active Rime page, independent of candidate layout. */
    suspend fun selectOnCurrentPage(idx: Int, expected: String? = null): Boolean
    suspend fun isEmpty(): Boolean
    suspend fun reset()
    suspend fun moveCursor(position: Int)
    suspend fun searchWords(input: String, schemaId: String): List<String>
    suspend fun conversionInput(): ConversionInput?
    suspend fun consumeConversion(input: ConversionInput): Boolean
    suspend fun chineseVariants(input: String): List<String>
    suspend fun radicalCandidates(input: String): List<String>

    /** Active Rime session choices, independent of Android's two stable subtypes. */
    suspend fun inputSchemas(): List<InputMethodEntry>
    suspend fun selectInputSchema(id: String): Boolean

    suspend fun enabledIme(): Array<InputMethodEntry>

    suspend fun toggleIme()
    suspend fun activateIme(ime: String)

    suspend fun currentIme(): InputMethodEntry

    suspend fun focus(focus: Boolean = true)
    suspend fun focusOutIn()
    suspend fun activate(uid: Int, pkgName: String)
    suspend fun deactivate(uid: Int)
    suspend fun setCapFlags(flags: CapabilityFlags)

    suspend fun toolbarSwitches(): List<RimeMenuSwitch>
    suspend fun statusArea(): Array<Action>

    suspend fun activateAction(id: Int)

    suspend fun getCandidates(offset: Int, limit: Int): Array<CandidateWord>

    suspend fun getCandidateActions(idx: Int): Array<CandidateAction>
    suspend fun triggerCandidateAction(idx: Int, actionIdx: Int, expected: String? = null)

    suspend fun setCandidatePagingMode(mode: Int)
    suspend fun offsetCandidatePage(delta: Int)

    suspend fun rimeIsEngineLoaded(): Boolean

    suspend fun rimePrepareWorkspace()
    suspend fun rimeHasUsableSchema(): Boolean

    /** Retries engine initialization if a previous startup failed. */
    suspend fun rimeEnsureEngine(): Boolean

    suspend fun rimeGetVersion(): String?

    suspend fun rimeIsMaintenanceMode(): Boolean

    /** librime's user and shared data directories, or null when unavailable. */
    suspend fun rimeGetDirectories(): RimeDirectories?

    suspend fun rimeSyncDirectory(): String?

    /** Export the named local databases without merging any other device's snapshots. */
    suspend fun rimeBackupDictionaries(names: List<String>)

    suspend fun rimeRestoreDictionaries(snapshots: List<File>, mergeLearning: ((String) -> Unit)? = null)

    /** Every schema librime can find, whether enabled or not. */
    suspend fun rimeGetAvailableSchemas(): List<RimeSchemaInfo>

    /** The enabled schema ids in their saved order. */
    suspend fun rimeGetSelectedSchemas(): List<String>

    /** Writes the enabled, ordered schema list to default.custom.yaml. */
    suspend fun rimeSetSelectedSchemas(ids: List<String>): Boolean

    /** The schema new sessions start with, or null when none was ever selected. */
    suspend fun rimeGetPreviousSchema(): String?

    /** Switches the schema for new sessions. False while librime is deploying. */
    suspend fun rimeSelectSchema(schemaId: String): Boolean

    /** Leaves of the effective config of `configId`, or null when it cannot be opened. */
    suspend fun rimeGetConfigLeaves(configId: String): List<RimeConfigLeaf>?

    /** Native stderr captured since the last clear, lines joined with '\n'. */
    suspend fun rimeReadNativeLog(): String

    suspend fun rimeClearNativeLog(resetOutcome: Boolean = true)

    suspend fun rimeDeploymentOutcome(): Int

    suspend fun <T> rimeWithIdleSession(training: Boolean = false, action: suspend () -> T): T

    suspend fun rimeSetWorkspaceBusy(busy: Boolean)

    /** Engine-managed light reload: non-full check, sessions released, schema menu refreshed. */
    suspend fun rimeReload()

    suspend fun rimeDeployFull()

    suspend fun rimeSync()

}
