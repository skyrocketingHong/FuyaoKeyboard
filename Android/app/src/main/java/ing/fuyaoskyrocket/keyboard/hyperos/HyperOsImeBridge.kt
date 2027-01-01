/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package ing.fuyaoskyrocket.keyboard.hyperos

import android.view.View
import android.view.ViewGroup
import android.widget.RelativeLayout
import androidx.core.view.allViews

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.view.WindowInsets
import android.view.WindowManager
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.utils.getSystemProperty
import timber.log.Timber
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Optional vendor bottom-bar hooks. Blur uses public APIs only. */
object HyperOsImeBridge {
    internal enum class Shortcut(val action: String) {
        Voice("miui.intent.action.START_IME_VOICE_INPUT"),
        Keyboard("miui.intent.action.SWITCH_KEYBOARD_TYPE"),
        Language("miui.intent.action.SWITCH_KEYBOARD_LANGUAGE");

        companion object {
            fun resolve(action: String?, target: String?, ownPackage: String): Shortcut? =
                if (target == ownPackage) entries.firstOrNull { it.action == action } else null
        }
    }

    /** HyperOS loads the bottom bar in the IME process and addresses this package explicitly. */
    internal fun listenForShortcuts(context: Context, onRequest: (Shortcut) -> Unit): AutoCloseable? {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                Shortcut.resolve(intent.action, intent.`package`, context.packageName)?.let(onRequest)
            }
        }
        return try {
            val filter = IntentFilter().apply { Shortcut.entries.forEach { addAction(it.action) } }
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            AutoCloseable { context.unregisterReceiver(receiver) }
        } catch (error: SecurityException) {
            Timber.w(error, "HyperOS keyboard shortcuts unavailable")
            null
        }
    }

    enum class MaterialLevel { AndroidGlass, GlassOnly, None }

    /** `labelRes` is a string resource of this package naming the item; `value` is the measured value. */
    data class Diagnostic(val labelRes: Int, val value: String)

    data class AppliedMaterial(val level: MaterialLevel, val fallbackReason: Int?)

    @Volatile
    var lastAppliedMaterial: AppliedMaterial? = null
        private set

    fun recordAppliedMaterial(level: MaterialLevel, fallbackReason: Int? = null) {
        lastAppliedMaterial = AppliedMaterial(level, fallbackReason)
    }

    // ---- device probes ----

    /** `ro.miui.support_miui_ime_bottom` is `1`. */
    val isHyperOs: Boolean by lazy { systemProperty(PROP_SUPPORT_MIUI_IME_BOTTOM) == "1" }

    /**
     * The system treats this IME as supporting the MIUI bottom bar
     * (`InputMethodServiceInjector.isImeSupport()`).
     *
     * The system raises the flag while the window is shown, so a `false` is kept only until the next
     * [onKeyboardWindowShown], where it is checked again.
     */
    val isMiuiBottomBarSupported: Boolean
        get() = bottomBarSupported ?: refreshBottomBarSupport()

    /** The bottom-bar manager class was injected into this process. */
    val isMiuiBottomBarInjected: Boolean
        get() = bottomManagerClass != null || loadBottomManagerClass()

    @Volatile
    private var lastBottomColor: String? = null

    /** The system may draw the vendor row even when the support probe returns false. */
    val hasVendorBottomArea: Boolean
        get() = isHyperOs || isMiuiBottomBarSupported || bottomManagerClass != null

    fun onKeyboardWindowShown(root: View) {
        refreshBottomBarSupport()
        // A dynamically loaded bottom module may have a different class loader.
        // Its actual presence also covers ROMs that decline the support/property probes.
        if (injectors.isNotEmpty() && bottomManagerClass == null) findBottomManager(root)
    }

    internal fun updateBottomBarColor(colors: BottomBarColorArgs, isDark: Boolean) {
        val submitted = call(
            customizeBottomViewColor, colors.flag, colors.background, colors.foreground, colors.secondary
        )
        lastBottomColor = if (submitted) {
            "#%08X\n#%08X\n#%08X".format(colors.background, colors.foreground, colors.secondary)
        } else null
        call(setMiuiPhraseThemeFollowInputMethod, phraseThemeArg(isDark))
    }

    /** Records the last insets seen by the input view, for diagnostics. */
    fun recordWindowInsets(insets: WindowInsets) {
        recordedInsets = RecordedInsets(
            navigationBarBottomPx = insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
            mandatoryGestureBottomPx = insets.getInsets(WindowInsets.Type.mandatorySystemGestures()).bottom,
            tappableElementBottomPx = insets.getInsets(WindowInsets.Type.tappableElement()).bottom,
        )
    }

    /**
     * Records the input view geometry, for diagnostics. [bottomPaddingPx] is the space the input view
     * keeps free below the keyboard for the system bar.
     */
    fun recordInputView(heightPx: Int, bottomPaddingPx: Int, bottomBackdropPx: Int) {
        recordedGeometry = RecordedGeometry(heightPx, bottomPaddingPx, bottomBackdropPx)
    }

    fun diagnostics(context: Context): List<Diagnostic> {
        val packageName = context.packageName
        val insets = recordedInsets
        val geometry = recordedGeometry
        return listOf(
            Diagnostic(R.string.hyperos_diag_hyperos_version, formatValue(hyperOsVersionName())),
            Diagnostic(
                R.string.hyperos_diag_android_version,
                formatAndroidVersion(Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
            ),
            Diagnostic(
                R.string.hyperos_diag_prop_support_ime_bottom,
                formatValue(systemProperty(PROP_SUPPORT_MIUI_IME_BOTTOM))
            ),
            Diagnostic(R.string.hyperos_diag_bottom_bar_supported, isMiuiBottomBarSupported.toString()),
            Diagnostic(R.string.hyperos_diag_bottom_bar_injected, isMiuiBottomBarInjected.toString()),
            Diagnostic(R.string.hyperos_diag_package_name, packageName),
            Diagnostic(
                R.string.hyperos_diag_bottom_color,
                lastBottomColor ?: context.getString(R.string.hyperos_diag_color_unavailable)
            ),
            Diagnostic(
                R.string.hyperos_diag_cross_window_blur,
                runCatching { context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled }
                    .getOrNull()?.toString() ?: UNKNOWN
            ),
            Diagnostic(R.string.hyperos_diag_nav_bar_inset, formatPx(insets?.navigationBarBottomPx)),
            Diagnostic(R.string.hyperos_diag_gesture_inset, formatPx(insets?.mandatoryGestureBottomPx)),
            Diagnostic(R.string.hyperos_diag_tappable_inset, formatPx(insets?.tappableElementBottomPx)),
            Diagnostic(
                R.string.hyperos_diag_input_view,
                formatPxPair(geometry?.heightPx, geometry?.bottomPaddingPx)
            ),
            Diagnostic(R.string.hyperos_diag_bottom_backdrop, formatPx(geometry?.bottomBackdropPx)),
        )
    }

    // ---- recorded state ----

    @Volatile
    private var bottomBarSupported: Boolean? = null

    @Volatile
    private var bottomManagerClass: Class<*>? = null

    @Volatile
    private var recordedInsets: RecordedInsets? = null

    @Volatile
    private var recordedGeometry: RecordedGeometry? = null

    private class RecordedInsets(
        val navigationBarBottomPx: Int,
        val mandatoryGestureBottomPx: Int,
        val tappableElementBottomPx: Int,
    )

    private class RecordedGeometry(val heightPx: Int, val bottomPaddingPx: Int, val bottomBackdropPx: Int)

    private fun systemProperty(key: String): String? = getSystemProperty(key).ifEmpty { null }

    private fun hyperOsVersionName(): String? =
        systemProperty(PROP_OS_VERSION_NAME) ?: systemProperty(PROP_MIUI_UI_VERSION_NAME)

    private fun refreshBottomBarSupport(): Boolean {
        val supported = runCatching { isImeSupport?.invoke(null) as? Boolean }.getOrNull()
            ?: runCatching {
                val value = isImeSupportField?.get(null)
                value == 1 || value == true
            }.getOrDefault(false)
        bottomBarSupported = supported
        return supported
    }

    /** Not cached on failure: the system loads the class into this process once it accepts the IME. */
    private fun loadBottomManagerClass(loader: ClassLoader? = javaClass.classLoader): Boolean {
        val clazz = runCatching {
            Class.forName(BOTTOM_MANAGER_CLASS, false, loader)
        }.getOrNull() ?: return false
        bottomManagerClass = clazz
        return true
    }

    private fun findBottomManager(root: View): Class<*>? {
        bottomManagerClass?.let { return it }
        val loader = root.allViews.firstOrNull {
            it.javaClass.name == "com.miui.inputmethod.InputMethodBottomView"
        }?.javaClass?.classLoader ?: return null
        return if (loadBottomManagerClass(loader)) bottomManagerClass else null
    }

    /** Only replace the two controls in our own injected IME window. The vendor
     * continues to own its reserved height, gesture strip and background. */
    internal class BottomSlots(val host: RelativeLayout, val left: View, val right: View) {
        private val leftVisibility = left.visibility
        private val rightVisibility = right.visibility

        fun owns(row: View, root: View) = host.isShown && host.rootView === root && row.parent === host &&
            host.height > 0 && left.parent === host && right.parent === host

        fun mount(row: View, height: Int) {
            if (row.parent !== host) {
                host.addView(row, RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
            } else if (row.layoutParams.height != height) {
                row.layoutParams = row.layoutParams.apply { this.height = height }
            }
            left.visibility = View.INVISIBLE
            right.visibility = View.INVISIBLE
        }

        fun restore(row: View) {
            if (row.parent === host) host.removeView(row)
            if (left.visibility == View.INVISIBLE) left.visibility = leftVisibility
            if (right.visibility == View.INVISIBLE) right.visibility = rightVisibility
        }
    }

    internal fun bottomSlots(input: View): BottomSlots? {
        if (!hasVendorBottomArea) return null
        val root = input.rootView
        val owner = findBottomManager(root) ?: return null
        return runCatching {
            fun control(name: String) = owner.getDeclaredField(name).apply { isAccessible = true }.get(null) as View
            val left = control("sLeftLayout")
            val right = control("sRightLayout")
            // On HyperOS 4 the background sBottomView is a sibling of the two
            // buttons. Use their verified common parent, never the background.
            val host = left.parent as? RelativeLayout ?: return null
            if (host.rootView !== root || !host.isShown || host.height == 0 ||
                right.parent !== host || left === right) return null
            BottomSlots(host, left, right)
        }.getOrNull()
    }

    private val injectors by lazy {
        listOf(
            "android.inputmethodservice.InputMethodServiceInjector",
            "android.inputmethodservice.InputMethodServiceStubImpl"
        ).mapNotNull { name ->
            runCatching { Class.forName(name, false, javaClass.classLoader) }.getOrNull()
        }
    }

    private val isImeSupport by lazy { injectorMethod("isImeSupport") }
    private val isImeSupportField by lazy {
        injectors.firstNotNullOfOrNull { owner ->
            runCatching { owner.getDeclaredField("sIsImeSupport").apply { isAccessible = true } }.getOrNull()
        }
    }
    private val customizeBottomViewColor by lazy {
        injectorMethod(
            "customizeBottomViewColor", java.lang.Boolean.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE
        )
    }
    private val setMiuiPhraseThemeFollowInputMethod by lazy {
        injectorMethod("setMiuiPhraseThemeFollowInputMethod", Integer.TYPE)
    }

    private fun injectorMethod(name: String, vararg types: Class<*>): Method? =
        injectors.firstNotNullOfOrNull { owner ->
            runCatching { owner.getDeclaredMethod(name, *types) }
                .recoverCatching { owner.getMethod(name, *types) }
                .getOrNull()?.takeIf { Modifier.isStatic(it.modifiers) }
                ?.also { runCatching { it.isAccessible = true } }
        }

    private fun call(method: Method?, vararg args: Any?): Boolean {
        if (method == null) return false
        return runCatching { method.invoke(null, *args) != false }
            .onFailure { Timber.d(it, "%s() failed", method.name) }
            .getOrDefault(false)
    }

    private const val PROP_SUPPORT_MIUI_IME_BOTTOM = "ro.miui.support_miui_ime_bottom"
    private const val PROP_OS_VERSION_NAME = "ro.mi.os.version.name"
    private const val PROP_MIUI_UI_VERSION_NAME = "ro.miui.ui.version.name"
    private const val BOTTOM_MANAGER_CLASS = "com.miui.inputmethod.InputMethodBottomManager"
}
