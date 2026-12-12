/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.core

import kotlinx.coroutines.flow.SharedFlow
import org.fcitx.fcitx5.android.rime.RimeConfigLeaf
import org.fcitx.fcitx5.android.rime.RimeDirectories
import org.fcitx.fcitx5.android.rime.RimeSchemaInfo
import java.io.File

/**
 * API of fcitx that hides lifecycle stuffs from [Fcitx]
 *
 * Functions can be safely used in any coroutine,
 * as the underlying operation is always dispatched in fcitx thread.
 */
interface FcitxAPI {

    enum class AddonDep {
        Required,
        Optional
    }

    /**
     * Subscribe this flow to receive event sent from fcitx
     */
    val eventFlow: SharedFlow<FcitxEvent<*>>

    val isReady: Boolean

    val inputMethodEntryCached: InputMethodEntry

    val statusAreaActionsCached: Array<Action>

    val clientPreeditCached: FormattedText

    val inputPanelCached: FcitxEvent.InputPanelEvent.Data

    fun setLogRule(verbose: Boolean)

    fun getAddonReverseDependencies(addon: String): List<Pair<String, AddonDep>>

    fun translate(str: String, domain: String = "fcitx5"): String

    suspend fun save()

    suspend fun reloadConfig()

    suspend fun sendKey(key: String, states: UInt = 0u, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun sendKey(c: Char, states: UInt = 0u, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun sendKey(sym: Int, states: UInt = 0u, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun sendKey(sym: KeySym, states: KeyStates, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun select(idx: Int): Boolean
    suspend fun isEmpty(): Boolean
    suspend fun reset()
    suspend fun moveCursor(position: Int)

    suspend fun availableIme(): Array<InputMethodEntry>
    suspend fun enabledIme(): Array<InputMethodEntry>

    suspend fun setEnabledIme(array: Array<String>)

    suspend fun toggleIme()
    suspend fun activateIme(ime: String)
    suspend fun enumerateIme(forward: Boolean = true)

    suspend fun currentIme(): InputMethodEntry

    suspend fun getGlobalConfig(): RawConfig

    suspend fun setGlobalConfig(config: RawConfig)

    suspend fun getAddonConfig(addon: String): RawConfig

    suspend fun setAddonConfig(addon: String, config: RawConfig)

    suspend fun getAddonSubConfig(addon: String, path: String): RawConfig

    suspend fun setAddonSubConfig(addon: String, path: String, config: RawConfig = RawConfig())

    suspend fun getImConfig(key: String): RawConfig

    suspend fun setImConfig(key: String, config: RawConfig)

    suspend fun addons(): Array<AddonInfo>
    suspend fun setAddonState(name: Array<String>, state: BooleanArray)


    suspend fun focus(focus: Boolean = true)
    suspend fun focusOutIn()
    suspend fun activate(uid: Int, pkgName: String)
    suspend fun deactivate(uid: Int)
    suspend fun setCapFlags(flags: CapabilityFlags)

    suspend fun statusArea(): Array<Action>

    suspend fun activateAction(id: Int)

    suspend fun getCandidates(offset: Int, limit: Int): Array<CandidateWord>

    suspend fun getCandidateActions(idx: Int): Array<CandidateAction>
    suspend fun triggerCandidateAction(idx: Int, actionIdx: Int)

    suspend fun setCandidatePagingMode(mode: Int)
    suspend fun offsetCandidatePage(delta: Int)

    suspend fun triggerCandidateListTabAction(id: Int)

    // librime, through the rime addon that owns its lifecycle

    /** Whether the rime addon instance exists. */
    suspend fun rimeIsEngineLoaded(): Boolean

    /** Loads the rime addon on demand. False when the addon is disabled or unavailable. */
    suspend fun rimeEnsureEngine(): Boolean

    suspend fun rimeGetVersion(): String?

    suspend fun rimeIsMaintenanceMode(): Boolean

    /** librime's user and shared data directories, or null when unavailable. */
    suspend fun rimeGetDirectories(): RimeDirectories?

    suspend fun rimeSyncDirectory(): String?

    suspend fun rimeRestoreDictionaries(snapshots: List<File>)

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

    suspend fun rimeClearNativeLog()

    suspend fun rimeDeploymentOutcome(): Int

    suspend fun rimeSetWorkspaceBusy(busy: Boolean)

    /** Engine-managed light reload: non-full check, sessions released, schema menu refreshed. */
    suspend fun rimeReload()

    suspend fun rimeDeployFull()

    suspend fun rimeSync()

}
