/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */
package org.fcitx.fcitx5.android.rime

/**
 * JNI bindings to librime, which is linked into the fcitx5 rime addon.
 *
 * Every function must be called on the fcitx thread: the addon and librime are
 * loaded there, and librime is not thread-safe. Use [org.fcitx.fcitx5.android.core.FcitxAPI],
 * whose `rime*` functions dispatch to that thread.
 *
 * Nothing here initializes or finalizes librime. The rime addon owns its lifecycle.
 */
object RimeNative {

    /** Whether librime is loaded into the process (its symbols can be resolved). */
    @JvmStatic
    external fun isLibrimeLoaded(): Boolean

    /** Whether the fcitx5 rime addon instance exists. */
    @JvmStatic
    external fun isEngineLoaded(): Boolean

    /** Loads the rime addon on demand. False when the addon is disabled or unavailable. */
    @JvmStatic
    external fun ensureEngine(): Boolean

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
    external fun clearNativeLog()

    @JvmStatic
    external fun getDeploymentOutcome(): Int

    @JvmStatic
    external fun setWorkspaceBusy(busy: Boolean)
}
