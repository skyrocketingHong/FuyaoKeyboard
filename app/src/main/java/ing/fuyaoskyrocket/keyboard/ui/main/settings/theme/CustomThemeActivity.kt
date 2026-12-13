/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package ing.fuyaoskyrocket.keyboard.ui.main.settings.theme

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.data.prefs.DialogButtons
import ing.fuyaoskyrocket.keyboard.data.prefs.NumberSetting
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsAction
import ing.fuyaoskyrocket.keyboard.data.prefs.SettingsGroup
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardPalette
import ing.fuyaoskyrocket.keyboard.data.theme.KeyboardSkin
import ing.fuyaoskyrocket.keyboard.data.theme.Theme
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeFilesManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeManager
import ing.fuyaoskyrocket.keyboard.data.theme.ThemeMonet
import ing.fuyaoskyrocket.keyboard.data.theme.ThemePreset
import ing.fuyaoskyrocket.keyboard.ui.compose.FuyaoKeyboardTheme
import ing.fuyaoskyrocket.keyboard.ui.compose.LocalPageHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.PageHeader
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsScreen
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.keyboard.ui.main.CropImageActivity.CropContract
import ing.fuyaoskyrocket.keyboard.ui.main.CropImageActivity.CropOption
import ing.fuyaoskyrocket.keyboard.ui.main.CropImageActivity.CropResult
import ing.fuyaoskyrocket.keyboard.utils.DarkenColorFilter
import ing.fuyaoskyrocket.keyboard.utils.parcelable
import ing.fuyaoskyrocket.keyboard.utils.toast
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

class CustomThemeActivity : AppCompatActivity() {

    sealed interface BackgroundResult : Parcelable {
        @Parcelize
        data class Updated(val theme: Theme.Custom) : BackgroundResult

        @Parcelize
        data class Created(val theme: Theme.Custom) : BackgroundResult

        @Parcelize
        data class Deleted(val name: String) : BackgroundResult
    }

    class Contract : ActivityResultContract<Theme.Custom?, BackgroundResult?>() {
        override fun createIntent(context: Context, input: Theme.Custom?): Intent =
            Intent(context, CustomThemeActivity::class.java).apply {
                putExtra(ORIGIN_THEME, input)
            }

        override fun parseResult(resultCode: Int, intent: Intent?): BackgroundResult? =
            intent?.parcelable(RESULT)
    }

    // Keep unsaved edits across rotation without putting a bitmap in saved instance state.
    class Draft : ViewModel() {
        lateinit var theme: Theme.Custom
        lateinit var original: Theme.Custom
        var palette by mutableStateOf(KeyboardPalette.Original)
        var bitmap: Bitmap? = null
        var cropped = false
        var source: File? = null
        var brightness by mutableIntStateOf(70)
        var darkKeys by mutableStateOf(false)
        var ready by mutableStateOf(false)
        var cropPending = false

        fun initialize(origin: Theme.Custom?) {
            if (this::theme.isInitialized) return
            theme = origin ?: run {
                val (name, cropped, source) = ThemeFilesManager.newCustomBackgroundImages()
                ThemePreset.TransparentDark.deriveCustomBackground(name, cropped.path, source.path)
            }
            original = theme
            brightness = (theme.backgroundImage?.brightness ?: 70).coerceIn(0, 100)
            darkKeys = !theme.isDark
            ready = theme.backgroundImage == null
        }

        override fun onCleared() {
            source?.delete()
        }
    }

    private val draft by viewModels<Draft>()
    private val creating by lazy { !intent.hasExtra(ORIGIN_THEME) || intent.parcelable<Theme.Custom>(ORIGIN_THEME) == null }
    private lateinit var preview: KeyboardPreviewUi
    private var filtered: BitmapDrawable? = null
    private var saving by mutableStateOf(false)

    private val crop = registerForActivityResult(CropContract()) { result ->
        draft.cropPending = false
        when (result) {
            CropResult.Fail -> if (creating) finish()
            is CropResult.Success -> loadCrop(result)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        draft.initialize(intent.parcelable(ORIGIN_THEME))
        preview = KeyboardPreviewUi(this, draft.theme)
        preview.onSizeMeasured = { w, h ->
            preview.root.layoutParams = FrameLayout.LayoutParams(w, h)
            if (creating && !draft.cropPending && draft.bitmap == null) {
                draft.cropPending = true
                crop.launch(CropOption.New(w, h))
            }
        }
        if (draft.bitmap != null) showImage()
        else if (!creating && draft.theme.backgroundImage != null) loadCrop(null)
        setContent { FuyaoKeyboardTheme { Editor() } }
    }

    private fun loadCrop(result: CropResult.Success?) {
        val background = draft.theme.backgroundImage ?: return
        draft.ready = false
        lifecycleScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    if (creating && result != null) {
                        val extension = MimeTypeMap.getSingleton()
                            .getExtensionFromMimeType(contentResolver.getType(result.srcUri))
                        val source = File.createTempFile("theme-", extension?.let { ".$it" } ?: "", cacheDir)
                        draft.source = source
                        checkNotNull(contentResolver.openInputStream(result.srcUri)).use { input ->
                            source.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                    checkNotNull(if (result != null) result.bitmap else BitmapFactory.decodeFile(background.croppedFilePath))
                }
                if (result != null) {
                    val extension = draft.source?.extension.orEmpty()
                    val path = if (extension.isEmpty()) background.srcFilePath else "${background.srcFilePath}.$extension"
                    draft.theme = draft.theme.copy(backgroundImage = background.copy(
                        srcFilePath = path, cropRect = result.rect, cropRotation = result.rotation
                    ))
                    draft.cropped = true
                }
                draft.bitmap = bitmap
                showImage()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(R.string.exception_theme_cropped_image)
                if (creating) finish() else draft.ready = true
            }
        }
    }

    private fun showImage() {
        filtered = BitmapDrawable(resources, checkNotNull(draft.bitmap)).apply {
            colorFilter = DarkenColorFilter(100 - draft.brightness)
        }
        preview.setBackground(checkNotNull(filtered))
        draft.ready = true
    }

    private fun setDarkKeys(enabled: Boolean) {
        val background = draft.theme.backgroundImage ?: return
        val template = if (enabled) ThemePreset.TransparentLight else ThemePreset.TransparentDark
        draft.darkKeys = enabled
        draft.theme = template.deriveCustomBackground(
            draft.theme.name, background.croppedFilePath, background.srcFilePath,
            draft.brightness, background.cropRect, background.cropRotation
        )
        preview.setTheme(draft.theme, filtered)
    }

    @Composable
    private fun SolidColors() {
        // A classic export stores concrete colors. Keep the live wallpaper option in the main color picker.
        val colors = remember {
            KeyboardPalette.entries.filter { KeyboardSkin.Classic.supports(it) && it != KeyboardPalette.Dynamic }
        }
        SettingsGroup {
            OverlayDropdownPreference(
                title = stringResource(R.string.material_palette),
                items = colors.map { stringResource(it.stringRes) },
                selectedIndex = colors.indexOf(draft.palette),
                enabled = !saving,
                onSelectedIndexChange = { index ->
                    val choice = colors[index]
                    val original = draft.original
                    draft.palette = choice
                    draft.theme = if (choice == KeyboardPalette.Original) original else {
                        val base = if (original.isDark) ThemeMonet.getDark() else ThemeMonet.getLight()
                        choice.resolve(base, ThemeManager.prefs.keyBorder.getValue())
                            .toCustom().copy(name = original.name, keyShadowColor = original.keyShadowColor)
                    }
                    preview.setTheme(draft.theme)
                }
            )
        }
    }

    @Composable
    private fun Editor() {
        var deleting by rememberSaveable { mutableStateOf(false) }
        val colors = MiuixTheme.colorScheme
        val header = PageHeader(stringResource(R.string.edit_theme), back = ::finish) {
            if (!creating) {
                if (!saving) GlassIconButton(onClick = { deleting = true }) {
                    Icon(
                        painterResource(R.drawable.gb_key_delete), stringResource(R.string.delete_theme),
                        Modifier.size(28.dp), tint = colors.error
                    )
                }
            }
            if (draft.ready && !saving) GlassIconButton(onClick = ::save) {
                Icon(
                    painterResource(R.drawable.gb_key_done), stringResource(R.string.save),
                    Modifier.size(28.dp), tint = colors.primary
                )
            }
        }
        CompositionLocalProvider(LocalPageHeader provides header) {
            SettingsScreen {
                AndroidView(
                    factory = { context ->
                        FrameLayout(context).apply {
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                            addView(preview.root)
                            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                                val w = preview.intrinsicWidth
                                val h = preview.intrinsicHeight
                                if (w > 0 && h > 0) {
                                    val scale = minOf(width.toFloat() / w, height.toFloat() / h)
                                    val x = (width - w * scale) / 2f
                                    val y = (height - h * scale) / 2f
                                    preview.root.apply {
                                        pivotX = 0f
                                        pivotY = 0f
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = x
                                        translationY = y
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(200.dp)
                )
                Spacer(Modifier.height(12.dp))
                if (draft.theme.backgroundImage == null) {
                    SolidColors()
                } else if (draft.ready) {
                    SettingsGroup {
                        SwitchPreference(
                            title = stringResource(R.string.dark_keys),
                            checked = draft.darkKeys, onCheckedChange = ::setDarkKeys, enabled = !saving
                        )
                        NumberSetting(
                            label = stringResource(R.string.brightness), value = draft.brightness,
                            default = 70, min = 0, max = 100, unit = "%",
                            onPreview = { if (!saving) filtered?.colorFilter = DarkenColorFilter(100 - it) }
                        ) { brightness ->
                            if (!saving) {
                                draft.brightness = brightness
                                filtered?.colorFilter = DarkenColorFilter(100 - brightness)
                            }
                        }
                        if (!creating) SettingsAction(R.string.recrop_image, enabled = !saving) {
                            val current = checkNotNull(draft.theme.backgroundImage)
                            draft.cropPending = true
                            crop.launch(CropOption.Edit(
                                preview.intrinsicWidth, preview.intrinsicHeight, Uri.fromFile(File(current.srcFilePath)),
                                current.cropRect, current.cropRotation
                            ))
                        }
                    }
                }
            }
        }
        WindowDialog(
            show = deleting,
            onDismissRequest = { deleting = false },
            title = stringResource(R.string.delete_theme),
            summary = stringResource(R.string.delete_theme_msg, draft.theme.name)
        ) {
            DialogButtons(stringResource(R.string.delete_theme), !saving, { deleting = false }, destructive = true) {
                deleting = false
                complete(BackgroundResult.Deleted(draft.theme.name))
            }
        }
    }

    private fun save() {
        if (!draft.ready || saving) return
        saving = true
        val theme = draft.theme
        val background = theme.backgroundImage?.copy(brightness = draft.brightness)
        lifecycleScope.launch {
            try {
                if (background != null && draft.cropped) {
                    withContext(Dispatchers.IO) {
                        draft.source?.copyTo(File(background.srcFilePath), overwrite = true)
                        val output = android.util.AtomicFile(File(background.croppedFilePath))
                        val stream = output.startWrite()
                        try {
                            check(checkNotNull(draft.bitmap).compress(Bitmap.CompressFormat.PNG, 100, stream))
                            output.finishWrite(stream)
                        } catch (e: Exception) {
                            output.failWrite(stream)
                            throw e
                        }
                    }
                }
                val updated = theme.copy(backgroundImage = background)
                complete(if (creating) BackgroundResult.Created(updated) else BackgroundResult.Updated(updated))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(R.string.exception_theme_cropped_image)
                saving = false
            }
        }
    }

    private fun complete(result: BackgroundResult) {
        setResult(RESULT_OK, Intent().apply { putExtra(RESULT, result) })
        finish()
    }

    companion object {
        const val RESULT = "result"
        const val ORIGIN_THEME = "origin_theme"
    }
}
