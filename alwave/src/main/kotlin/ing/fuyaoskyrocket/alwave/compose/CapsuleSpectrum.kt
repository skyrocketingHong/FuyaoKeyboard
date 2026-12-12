// SPDX-License-Identifier: MIT
package ing.fuyaoskyrocket.alwave.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView

/** Optional Compose UI adapter. Supply a sized modifier. Use [bind] to attach
 * a main-thread target sink once and [unbind] to detach it. The [configure] block
 * runs on recomposition, not on every audio frame. */
@Composable
fun CapsuleSpectrum(
    modifier: Modifier = Modifier,
    bandCount: Int = 6,
    paused: Boolean = false,
    bind: (CapsuleSpectrumView) -> Unit = {},
    unbind: (CapsuleSpectrumView) -> Unit = {},
    configure: CapsuleSpectrumView.() -> Unit = {}
) {
    AndroidView(
        factory = { context -> CapsuleSpectrumView(context).also(bind) },
        modifier = modifier,
        onRelease = { view ->
            unbind(view)
            view.reset()
            view.shader = null
            view.onDrawFrame = null
            view.bandColor = null
        },
        update = {
            it.bandCount = bandCount
            it.isPaused = paused
            it.configure()
        }
    )
}
