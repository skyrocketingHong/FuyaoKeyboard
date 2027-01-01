// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import android.net.Uri
import kotlinx.coroutines.Job
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreference
import ing.fuyaoskyrocket.keyboard.data.prefs.ManagedPreferenceEnum
import ing.fuyaoskyrocket.keyboard.rime.update.RimeUpdateService
import ing.fuyaoskyrocket.keyboard.rime.update.WanxiangStatus

enum class InputModel(override val stringRes: Int, val description: Int) : ManagedPreferenceEnum {
    Traditional(R.string.input_traditional, R.string.input_traditional_hint),
    Smart(R.string.input_smart, R.string.input_smart_hint),
    Hybrid(R.string.input_hybrid, R.string.input_hybrid_hint);

    val local get() = this != Traditional

    companion object : ManagedPreference.StringLikeCodec<InputModel> {
        // Older Local installations enhanced the unmodified Rime candidates (including Wanxiang).
        override fun decode(raw: String): InputModel? =
            if (raw == "Local") Hybrid else entries.firstOrNull { it.name == raw }
    }
}

/** Traditional keeps its own grammar choice when temporarily switching to another mode. */
internal data class InputMode(val model: InputModel, val traditionalWanxiang: Boolean) {
    val wanxiang get() = when (model) {
        InputModel.Traditional -> traditionalWanxiang
        InputModel.Smart -> false
        InputModel.Hybrid -> true
    }

    fun withWanxiang(enable: Boolean) = when (model) {
        InputModel.Traditional -> copy(traditionalWanxiang = enable)
        else -> copy(model = if (enable) InputModel.Hybrid else InputModel.Smart)
    }

    /** It must be possible to switch off the local ranker without downloading another model. */
    fun forInstalled(state: WanxiangStatus) =
        if (model == InputModel.Traditional && state.canToggle && !state.installed)
            withWanxiang(false) else this

    fun publish() = AppPrefs.getInstance().keyboard.saveInputMode(this)

    companion object {
        fun current() = AppPrefs.getInstance().keyboard.run {
            InputMode(inputModel.getValue(), traditionalWanxiang.getValue())
        }
    }
}

internal enum class ModeChange { Preference, Redeploy, ModelRequired }

internal fun InputMode.changeNeeded(state: WanxiangStatus): ModeChange = when {
    !state.canToggle -> ModeChange.Preference
    wanxiang && !state.installed -> ModeChange.ModelRequired
    state.configured == wanxiang && state.enabled == wanxiang -> ModeChange.Preference
    else -> ModeChange.Redeploy
}

/** The update queue owns redeployment. Never write a requested mode on failure or cancellation. */
internal fun InputMode.applyMode(state: WanxiangStatus, archive: Uri? = null, success: () -> Unit = {}): Job? {
    if (RimeUpdateService.manager.state.value.isInProgress) return null
    val committed = {
        publish()
        success()
    }
    if (changeNeeded(state) != ModeChange.Preference) return RimeUpdateService.setWanxiang(wanxiang, archive, committed)
    committed()
    return null
}
