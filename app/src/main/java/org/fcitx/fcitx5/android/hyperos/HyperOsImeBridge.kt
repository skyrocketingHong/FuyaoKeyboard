/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

package org.fcitx.fcitx5.android.hyperos

import android.content.Context
import android.graphics.Point
import android.graphics.drawable.Drawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.getSystemProperty
import timber.log.Timber
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

// Class<*> parameters reject the nullable Class<T>? that KClass.javaPrimitiveType yields
private val BOOLEAN_TYPE: Class<Boolean> = java.lang.Boolean.TYPE
private val INT_TYPE: Class<Int> = java.lang.Integer.TYPE

/**
 * The only place that reaches HyperOS-specific parts of the framework, and it does so only by
 * reflection. A missing class, method or field means the device does not support the feature: it is
 * logged at debug level and skipped, so other devices behave as if the bridge did not exist.
 * Nothing here throws to callers.
 */
object HyperOsImeBridge {

    enum class MaterialLevel { SystemMaterial, AospBlur, Approximate, None }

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

    val materialLevel: MaterialLevel
        get() = decideMaterialLevel(probeMaterial().material)

    // ---- used by the IME service and by the skin ----

    /** Called from `InputMethodService.onWindowShown()`. */
    fun onKeyboardWindowShown(service: InputMethodService) {
        refreshBottomBarSupport()
        service.window?.window?.decorView?.let { recordHostView(it) }
        materialized.values.forEach(MaterialState::onWindowShown)
    }

    /** Called from `InputMethodService.onWindowHidden()`. */
    fun onKeyboardWindowHidden() {
        materialized.values.forEach(MaterialState::cancelWindowTypeSwitch)
    }

    /** Re-tints the MIUI bottom bar; `backgroundColor` is the keyboard's background colour. */
    fun updateBottomBarColor(backgroundColor: Int, isDark: Boolean, transparent: Boolean = false) {
        val colors = bottomBarColorArgs(backgroundColor, transparent)
        call(
            customizeBottomViewColor.value, null,
            colors.flag, colors.background, colors.inverseOpaque, colors.inverseTranslucent
        )
        call(setMiuiPhraseThemeFollowInputMethod.value, null, phraseThemeArg(isDark))
    }

    /** Enables the panel blur on `view` with the system material. Returns false when unsupported. */
    fun applySystemMaterial(view: View, panelColor: Int, radiusPx: Int): Boolean {
        if (radiusPx <= 0 || !view.isAttachedToWindow || !view.isHardwareAccelerated ||
            probeBlurWhitelist(view, view.context.packageName) == false
        ) {
            return false
        }
        call(setPassWindowBlurEnabled.value, view, true)
        call(setMiBlurWinType.value, view, WIN_TYPE_SHOWING)
        call(setMixEffectEnabled.value, view, false)
        val applied = call(setMiBackgroundBlurMode.value, view, 1) &&
            call(setMiBackgroundBlurRadius.value, view, radiusPx) &&
            call(setMiViewBlurMode.value, view, 1)
        if (!applied) {
            resetSystemMaterial(view)
            return false
        }
        val osVersionCode = leadingInt(systemProperty(PROP_OS_VERSION_CODE)) ?: 0
        if (osVersionCode >= MIN_BLEND_COLOR_OS_VERSION_CODE) {
            val colors = arrayListOf(Point(panelColor, 1))
            call(setMiBackgroundBlendColors.value, view, colors)
        }
        call(setMiBackgroundBlurType.value, view, 0)
        call(setHyperMaterialEnabled.value, null, true)
        val enabled = runCatching { getPassWindowBlurEnabled.value?.invoke(view) as? Boolean }.getOrNull()
        if (enabled == false) {
            resetSystemMaterial(view)
            return false
        }

        materialized.remove(view)?.cancelWindowTypeSwitch()
        materialized[view] = MaterialState(view).also { it.scheduleWindowTypeSwitch() }
        return true
    }

    /**
     * Use the same compositor drawable as Window.setBackgroundBlurRadius, scoped to one
     * keyboard-sized view. Window blur itself would cover the entire full-height IME window.
     * Not every Android release exposes these framework methods to third-party applications.
     */
    fun applyPanelBlur(view: View, radiusPx: Int, topCornerPx: Float): Boolean {
        if (!view.isAttachedToWindow || !view.isHardwareAccelerated || radiusPx <= 0) return false
        return runCatching {
            val root = getViewRootImpl.value?.invoke(view) ?: return false
            val factory = findMethod(root.javaClass, "createBackgroundBlurDrawable") ?: return false
            val blur = factory.invoke(root) as? Drawable ?: return false
            val setRadius = findMethod(blur.javaClass, "setBlurRadius", INT_TYPE)
            val float = java.lang.Float.TYPE
            val setCorners = findMethod(blur.javaClass, "setCornerRadius", float, float, float, float)
            if (!call(setRadius, blur, radiusPx)) {
                blur.setVisible(false, false)
                return false
            }
            call(setCorners, blur, topCornerPx, topCornerPx, 0f, 0f)
            view.background = blur
            true
        }.onFailure { Timber.d(it, "Could not request panel-scoped cross-window blur") }.getOrDefault(false)
    }

    fun clearPanelBlur(view: View) {
        val blur = view.background ?: return
        blur.setVisible(false, false)
        view.background = null
    }

    /** Undoes [applySystemMaterial] on `view`. Call on the main thread. */
    fun clearSystemMaterial(view: View) {
        val state = materialized.remove(view) ?: return
        state.cancelWindowTypeSwitch()
        resetSystemMaterial(view)
    }

    private fun resetSystemMaterial(view: View) {
        call(setPassWindowBlurEnabled.value, view, false)
        call(setMiBackgroundBlurMode.value, view, 0)
        call(setMiBackgroundBlurRadius.value, view, 0)
        call(setMiViewBlurMode.value, view, 0)
        call(setMiBackgroundBlurType.value, view, 0)
        call(clearMiBackgroundBlendColor.value, view)
        // the setter is static, so it stays on while another view keeps the material
        call(setHyperMaterialEnabled.value, null, materialized.isNotEmpty())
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
    fun recordInputView(heightPx: Int, bottomPaddingPx: Int) {
        recordedGeometry = RecordedGeometry(heightPx, bottomPaddingPx)
    }

    /** Records a view of the IME window (decor view), used for reflection probes that need a View. */
    fun recordHostView(view: View) {
        lastBlurWhitelist = probeBlurWhitelist(view, view.context.packageName)
    }

    fun diagnostics(context: Context): List<Diagnostic> {
        val packageName = context.packageName
        val probes = probeMaterial()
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
                R.string.hyperos_diag_prop_blur_supported,
                formatValue(systemProperty(PROP_BACKGROUND_BLUR_SUPPORTED))
            ),
            Diagnostic(
                R.string.hyperos_diag_prop_visual_release,
                formatValue(systemProperty(PROP_ADVANCED_VISUAL_RELEASE))
            ),
            Diagnostic(
                R.string.hyperos_diag_prop_os_version_code,
                formatValue(systemProperty(PROP_OS_VERSION_CODE))
            ),
            Diagnostic(
                R.string.hyperos_diag_prop_blur_status_default,
                formatValue(systemProperty(PROP_BACKGROUND_BLUR_STATUS_DEFAULT))
            ),
            Diagnostic(
                R.string.hyperos_diag_prop_bionic_material_supported,
                formatValue(systemProperty(PROP_BIONIC_MATERIAL_SUPPORTED))
            ),
            Diagnostic(R.string.hyperos_diag_setting_background_blur_enable, formatValue(probes.blurSetting)),
            Diagnostic(
                R.string.hyperos_diag_blur_whitelist,
                lastBlurWhitelist?.toString() ?: UNKNOWN,
            ),
            Diagnostic(
                R.string.hyperos_diag_hidden_methods,
                recipeViewMethods.count { it.value != null }.toString()
            ),
            Diagnostic(
                R.string.hyperos_diag_cross_window_blur,
                probes.material.crossWindowBlurEnabled?.toString() ?: UNKNOWN
            ),
            Diagnostic(R.string.hyperos_diag_material_level, decideMaterialLevel(probes.material).name),
            Diagnostic(R.string.hyperos_diag_nav_bar_inset, formatPx(insets?.navigationBarBottomPx)),
            Diagnostic(R.string.hyperos_diag_gesture_inset, formatPx(insets?.mandatoryGestureBottomPx)),
            Diagnostic(R.string.hyperos_diag_tappable_inset, formatPx(insets?.tappableElementBottomPx)),
            Diagnostic(
                R.string.hyperos_diag_input_view,
                formatPxPair(geometry?.heightPx, geometry?.bottomPaddingPx)
            ),
        )
    }

    // ---- recorded state ----

    @Volatile
    private var bottomBarSupported: Boolean? = null

    @Volatile
    private var bottomManagerClass: Class<*>? = null

    @Volatile
    private var lastBlurWhitelist: Boolean? = null

    @Volatile
    private var recordedInsets: RecordedInsets? = null

    @Volatile
    private var recordedGeometry: RecordedGeometry? = null

    private class RecordedInsets(
        val navigationBarBottomPx: Int,
        val mandatoryGestureBottomPx: Int,
        val tappableElementBottomPx: Int,
    )

    private class RecordedGeometry(val heightPx: Int, val bottomPaddingPx: Int)

    /** Views that got the system material. Only touched on the main thread. */
    private val materialized = WeakHashMap<View, MaterialState>()

    private val handler = Handler(Looper.getMainLooper())

    /** Holds no strong reference to its view, so a forgotten view can still be collected. */
    private class MaterialState(view: View) {
        private val reference = WeakReference(view)
        private val settleWindowType = Runnable {
            reference.get()?.let { call(setMiBlurWinType.value, it, WIN_TYPE_SETTLED) }
        }

        /** Recipe: the window type is 65536 while the keyboard shows, and becomes 1 after 500 ms. */
        fun scheduleWindowTypeSwitch() {
            handler.removeCallbacks(settleWindowType)
            handler.postDelayed(settleWindowType, WINDOW_TYPE_SETTLE_DELAY_MS)
        }

        fun onWindowShown() {
            reference.get()?.let { call(setMiBlurWinType.value, it, WIN_TYPE_SHOWING) }
            scheduleWindowTypeSwitch()
        }

        fun cancelWindowTypeSwitch() {
            handler.removeCallbacks(settleWindowType)
        }
    }

    // ---- probes ----

    private fun systemProperty(key: String): String? = getSystemProperty(key).ifEmpty { null }

    private fun hyperOsVersionName(): String? =
        systemProperty(PROP_OS_VERSION_NAME) ?: systemProperty(PROP_MIUI_UI_VERSION_NAME)

    /** Application context for callers that have none; `null` before the Application exists. */
    private fun contextOrNull(): Context? = runCatching { appContext }.getOrNull()

    private fun refreshBottomBarSupport(): Boolean {
        val supported = runCatching {
            isImeSupport.value?.invoke(null) as? Boolean
                ?: isImeSupportField.value?.getInt(null)?.let { it == 1 }
                ?: false
        }.getOrElse {
            Timber.d(it, "isImeSupport() failed")
            false
        }
        bottomBarSupported = supported
        return supported
    }

    /** Not cached on failure: the system loads the class into this process once it accepts the IME. */
    private fun loadBottomManagerClass(): Boolean {
        val clazz = runCatching {
            Class.forName(BOTTOM_MANAGER_CLASS, false, javaClass.classLoader)
        }.getOrNull() ?: return false
        bottomManagerClass = clazz
        return true
    }

    private fun probeMaterial(): Probes {
        val context = contextOrNull()
        val blurSetting = context?.let { readBackgroundBlurSetting(it) }
        return Probes(
            material = MaterialProbes(
                isHyperOs = isHyperOs,
                blurSupported = systemProperty(PROP_BACKGROUND_BLUR_SUPPORTED)?.let(::isTruthy),
                blurSettingEnabled = leadingInt(blurSetting)?.let { it == 1 },
                vendorBlurMethodsPresent = setMiBackgroundBlurMode.value != null &&
                    setMiBackgroundBlurRadius.value != null && setMiViewBlurMode.value != null,
                crossWindowBlurEnabled = context?.let { isCrossWindowBlurEnabled(it) },
            ),
            blurSetting = blurSetting,
        )
    }

    private fun readBackgroundBlurSetting(context: Context): String? = runCatching {
        Settings.Secure.getString(context.contentResolver, SETTING_BACKGROUND_BLUR_ENABLE)
    }.getOrElse {
        Timber.d(it, "Settings.Secure.%s is unreadable", SETTING_BACKGROUND_BLUR_ENABLE)
        null
    }

    private fun isCrossWindowBlurEnabled(context: Context): Boolean? = runCatching {
        context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled()
    }.getOrElse {
        Timber.d(it, "isCrossWindowBlurEnabled() failed")
        null
    }

    private fun probeBlurWhitelist(view: View, packageName: String): Boolean? =
        runCatching {
            isPassWindowBlurWhitelisted.value?.invoke(view, packageName) as? Boolean
        }.getOrElse {
            Timber.d(it, "isPassWindowBlurWhitelisted() failed")
            null
        }

    private class Probes(val material: MaterialProbes, val blurSetting: String?)

    // ---- reflected members, resolved once ----

    private val injectorClasses = listOf(
        "android.inputmethodservice.InputMethodServiceInjector",
        "android.inputmethodservice.InputMethodServiceStubImpl",
    )

    /** The first injector class name the framework has, or `null` on other devices. */
    private val injectorClass: Class<*>? by lazy {
        injectorClasses.firstNotNullOfOrNull { name ->
            runCatching { Class.forName(name, false, javaClass.classLoader) }.getOrNull()
        }
    }

    private val isImeSupport: Lazy<Method?> = lazy {
        injectorClass?.let { findMethod(it, "isImeSupport") }
    }

    private val isImeSupportField: Lazy<Field?> = lazy {
        injectorClass?.let { findField(it, "sIsImeSupport") }
    }

    private val customizeBottomViewColor: Lazy<Method?> = lazy {
        injectorClass?.let {
            findMethod(
                it, "customizeBottomViewColor",
                BOOLEAN_TYPE, INT_TYPE,
                INT_TYPE, INT_TYPE
            )
        }
    }

    private val setMiuiPhraseThemeFollowInputMethod: Lazy<Method?> = lazy {
        injectorClass?.let {
            findMethod(it, "setMiuiPhraseThemeFollowInputMethod", INT_TYPE)
        }
    }

    private val setHyperMaterialEnabled: Lazy<Method?> = lazy {
        injectorClass?.let { findMethod(it, "setHyperMaterialEnabled", BOOLEAN_TYPE) }
    }

    private fun viewMethod(name: String, vararg parameterTypes: Class<*>): Lazy<Method?> =
        lazy { findMethod(View::class.java, name, *parameterTypes) }

    private val setPassWindowBlurEnabled =
        viewMethod("setPassWindowBlurEnabled", BOOLEAN_TYPE)
    private val getPassWindowBlurEnabled = viewMethod("getPassWindowBlurEnabled")
    private val getViewRootImpl = viewMethod("getViewRootImpl")
    private val setMiBlurWinType = viewMethod("setMiBlurWinType", INT_TYPE)
    private val setMixEffectEnabled = viewMethod("setMixEffectEnabled", BOOLEAN_TYPE)
    private val setMiBackgroundBlurMode =
        viewMethod("setMiBackgroundBlurMode", INT_TYPE)
    private val setMiBackgroundBlurRadius =
        viewMethod("setMiBackgroundBlurRadius", INT_TYPE)
    private val setMiViewBlurMode = viewMethod("setMiViewBlurMode", INT_TYPE)
    private val setMiBackgroundBlendColors =
        viewMethod("setMiBackgroundBlendColors", ArrayList::class.java)
    private val setMiBackgroundBlurType =
        viewMethod("setMiBackgroundBlurType", INT_TYPE)

    /** The recipe's calls 1–8, in order. */
    private val recipeViewMethods = listOf(
        setPassWindowBlurEnabled,
        setMiBlurWinType,
        setMixEffectEnabled,
        setMiBackgroundBlurMode,
        setMiBackgroundBlurRadius,
        setMiViewBlurMode,
        setMiBackgroundBlendColors,
        setMiBackgroundBlurType,
    )

    private val clearMiBackgroundBlendColor = viewMethod("clearMiBackgroundBlendColor")
    private val isPassWindowBlurWhitelisted =
        viewMethod("isPassWindowBlurWhitelisted", String::class.java)

    private fun findMethod(owner: Class<*>, name: String, vararg parameterTypes: Class<*>): Method? =
        runCatching { owner.getDeclaredMethod(name, *parameterTypes) }
            .recoverCatching { owner.getMethod(name, *parameterTypes) }
            .onFailure { Timber.d(it, "%s.%s() not found", owner.simpleName, name) }
            .getOrNull()
            ?.also { runCatching { it.isAccessible = true } }

    private fun findField(owner: Class<*>, name: String): Field? =
        runCatching { owner.getDeclaredField(name) }
            .onFailure { Timber.d(it, "%s.%s not found", owner.simpleName, name) }
            .getOrNull()
            ?.also { runCatching { it.isAccessible = true } }

    /** Invokes [method]; a failure is logged at debug level and reported as `false`. */
    private fun call(method: Method?, target: Any?, vararg args: Any?): Boolean {
        if (method == null) return false
        return runCatching { method.invoke(target, *args) != false }
            .onFailure { Timber.d(it, "%s() failed", method.name) }
            .getOrDefault(false)
    }

    private const val PROP_SUPPORT_MIUI_IME_BOTTOM = "ro.miui.support_miui_ime_bottom"
    private const val PROP_OS_VERSION_NAME = "ro.mi.os.version.name"
    private const val PROP_MIUI_UI_VERSION_NAME = "ro.miui.ui.version.name"
    private const val PROP_OS_VERSION_CODE = "ro.mi.os.version.code"
    private const val PROP_BACKGROUND_BLUR_SUPPORTED = "persist.sys.background_blur_supported"
    private const val PROP_ADVANCED_VISUAL_RELEASE = "persist.sys.advanced_visual_release"
    private const val PROP_BACKGROUND_BLUR_STATUS_DEFAULT = "persist.sys.background_blur_status_default"
    private const val PROP_BIONIC_MATERIAL_SUPPORTED = "persist.sys.bionic_material_supported"
    private const val SETTING_BACKGROUND_BLUR_ENABLE = "background_blur_enable"

    private const val BOTTOM_MANAGER_CLASS = "com.miui.inputmethod.InputMethodBottomManager"

    /** Window type while the keyboard shows, and the one it settles to 500 ms later. */
    private const val WIN_TYPE_SHOWING = 65536
    private const val WIN_TYPE_SETTLED = 1
    private const val WINDOW_TYPE_SETTLE_DELAY_MS = 500L
}
