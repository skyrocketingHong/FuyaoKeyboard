/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package ing.fuyaoskyrocket.keyboard.rime

import androidx.annotation.Keep
import ing.fuyaoskyrocket.keyboard.core.CandidateWord

/** A single, consistent read of the current commit, preedit, schema and candidate menu. */
@Keep
class RimeFrame(
    val commit: String,
    val preedit: String,
    val cursorBytes: Int,
    val schemaId: String,
    val schemaName: String,
    val ascii: Boolean,
    val highlighted: Int,
    val hasPrevious: Boolean,
    val hasNext: Boolean,
    val candidates: Array<CandidateWord>,
    val handled: Boolean,
    val wholeCandidate: Boolean
)

/** Direct bindings to the prebuilt librime. Only the serial engine dispatcher may call these. */
internal object RimeNative {

    init {
        System.loadLibrary("fuyao-rime")
    }

    @JvmStatic external fun start(user: String, shared: String, verbose: Boolean, full: Boolean): Boolean
    @JvmStatic external fun stop()
    @JvmStatic external fun setLogRule(verbose: Boolean)
    @JvmStatic external fun isEngineLoaded(): Boolean
    @JvmStatic external fun deploy(full: Boolean)
    @JvmStatic external fun sync()
    @JvmStatic external fun closeDictionaries(): Boolean
    @JvmStatic external fun setClient(packageName: String)
    @JvmStatic external fun snapshot(paged: Boolean): RimeFrame?
    @JvmStatic external fun processKey(key: Int, modifiers: Int, paged: Boolean): RimeFrame?
    @JvmStatic external fun clearComposition()
    @JvmStatic external fun commitComposition(): Boolean
    @JvmStatic external fun convertChinese(directory: String, text: String, traditional: Boolean): String?
    @JvmStatic external fun searchWords(schema: String, input: String): Array<CandidateWord>?
    @JvmStatic external fun rawInput(): String?
    @JvmStatic external fun setCaret(position: Int)
    @JvmStatic external fun changePage(backward: Boolean)
    @JvmStatic external fun candidates(offset: Int, limit: Int): Array<CandidateWord>?
    @JvmStatic external fun selectCandidate(index: Int, paged: Boolean): Boolean
    @JvmStatic external fun deleteCandidate(index: Int, paged: Boolean)
    @JvmStatic external fun setOption(name: String, value: Boolean)
    @JvmStatic external fun getOption(name: String): Boolean
    @JvmStatic external fun switchSchema(schema: String): Boolean
    @JvmStatic external fun getSwitches(schema: String): Array<Array<String>>?
    @JvmStatic external fun getEnabledSchemas(): Array<Array<String>>?

    /** librime version, or null when its API is unavailable. */
    @JvmStatic
    external fun getVersion(): String?

    @JvmStatic
    external fun isMaintenanceMode(): Boolean

    /** `[userDir, sharedDir]`, or null when unavailable. */
    @JvmStatic
    external fun getDirectories(): Array<String>?

    @JvmStatic
    external fun getSyncDirectory(): String?

    @JvmStatic
    external fun restoreUserDictionary(snapshot: String): Boolean

    /** Rows of `[schemaId, name, version, author, description, location]`, null on native failure. */
    @JvmStatic
    external fun getAvailableSchemas(): Array<Array<String?>>?

    /** The enabled schema ids in their saved order, or null on native failure. */
    @JvmStatic
    external fun getSelectedSchemas(): Array<String>?

    /** Writes the ordered schema list to default.custom.yaml. Returns the save result. */
    @JvmStatic
    external fun setSelectedSchemas(ids: Array<String>): Boolean

    /** The schema new sessions start with (`var/previously_selected_schema` in user.yaml). */
    @JvmStatic
    external fun getPreviousSchema(): String?

    /** Switches the schema for new sessions. False while librime is deploying. */
    @JvmStatic
    external fun selectSchema(schemaId: String): Boolean

    /** Rows of `[path, type, value]` for every leaf of the config, or null when it cannot be opened. */
    @JvmStatic
    external fun getConfigLeaves(configId: String): Array<Array<String>>?

    /** Native stderr captured so far, lines joined with '\n'. */
    @JvmStatic
    external fun readNativeLog(): String

    @JvmStatic
    external fun clearNativeLog(resetOutcome: Boolean)

    @JvmStatic
    external fun getDeploymentOutcome(): Int
}
