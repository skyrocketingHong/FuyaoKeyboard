/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024-2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.ui.main

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.viewinterop.AndroidView
import com.canhub.cropper.CropImageOptions
import com.canhub.cropper.CropImageView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.ui.compose.SettingsTheme
import ing.fuyaoskyrocket.keyboard.ui.compose.drawBehindSystemBars
import ing.fuyaoskyrocket.keyboard.utils.parcelable
import ing.fuyaoskyrocket.keyboard.utils.toast
import ing.fuyaoskyrocket.ui.component.*
import kotlinx.parcelize.IgnoredOnParcel
import kotlinx.parcelize.Parcelize
import splitties.dimensions.dp
import java.io.File

class CropImageActivity : AppCompatActivity() {

    companion object {
        const val CROP_OPTIONS = "crop_options"
        const val CROP_RESULT = "crop_result"
    }

    sealed class CropOption : Parcelable {
        abstract val width: Int
        abstract val height: Int

        @Parcelize
        data class New(override val width: Int, override val height: Int) : CropOption()

        @Parcelize
        data class Edit(
            override val width: Int,
            override val height: Int,
            val sourceUri: Uri,
            val initialRect: Rect? = null,
            val initialRotation: Int = 0
        ) : CropOption()
    }

    sealed class CropResult : Parcelable {
        @Parcelize
        data object Fail : CropResult()

        @Parcelize
        data class Success(
            val rect: Rect,
            val rotation: Int,
            val file: File,
            val srcUri: Uri
        ) : CropResult() {
            // TODO: find some way to transfer large Bitmap without writing to file
            @IgnoredOnParcel
            private var _bitmap: Bitmap? = null
            val bitmap: Bitmap
                get() {
                    _bitmap?.let { return it }
                    return BitmapFactory.decodeFile(file.path).also {
                        _bitmap = it
                        file.delete()
                    }
                }
        }
    }

    class CropContract : ActivityResultContract<CropOption, CropResult>() {
        override fun createIntent(context: Context, input: CropOption): Intent {
            return Intent(context, CropImageActivity::class.java).putExtra(CROP_OPTIONS, input)
        }

        override fun parseResult(resultCode: Int, intent: Intent?): CropResult {
            val result = intent?.parcelable<CropResult.Success>(CROP_RESULT)
            if (resultCode != RESULT_OK || result == null) {
                return CropResult.Fail
            }
            return result
        }
    }

    private lateinit var cropOption: CropOption

    private lateinit var cropView: CropImageView
    private lateinit var sourceImageUri: Uri
    private var ready by mutableStateOf(false)

    private val launcher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) finish() else load(uri, null)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setRecentsScreenshotEnabled(false)
        cropOption = intent.parcelable<CropOption>(CROP_OPTIONS) ?: CropOption.New(1, 1)
        drawBehindSystemBars()
        cropView = CropImageView(this).apply {
            setImageCropOptions(CropImageOptions(
                snapRadius = 0f,
                guidelines = CropImageView.Guidelines.ON_TOUCH,
                showProgressBar = false,
                borderLineThickness = dp(1f),
                borderCornerOffset = 0f
            ))
            setAspectRatio(cropOption.width, cropOption.height)
        }
        setContent { SettingsTheme { CropEditor() } }

        val uri = savedInstanceState?.parcelable<Uri>("source") ?: (cropOption as? CropOption.Edit)?.sourceUri
        // ActivityResultRegistry delivers the pending picker result after rotation.
        if (uri != null) load(uri, savedInstanceState)
        else if (savedInstanceState == null) launcher.launch("image/*")
    }

    private fun load(uri: Uri, saved: Bundle?) {
        sourceImageUri = uri
        val edit = cropOption as? CropOption.Edit
        cropView.setOnSetImageUriCompleteListener { view, _, error ->
            view.setOnSetImageUriCompleteListener(null)
            if (error != null) {
                toast(R.string.exception_theme_cropped_image)
                finish()
            } else {
                if (saved?.containsKey("degrees") == true) {
                    view.rotatedDegrees = saved.getInt("degrees")
                    view.isFlippedHorizontally = saved.getBoolean("horizontal")
                    view.isFlippedVertically = saved.getBoolean("vertical")
                    view.cropRect = saved.parcelable<Rect>("rect")
                } else if (edit != null) {
                    view.rotatedDegrees = edit.initialRotation
                    view.cropRect = edit.initialRect
                }
                ready = true
            }
        }
        cropView.setImageUriAsync(uri)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::sourceImageUri.isInitialized) outState.putParcelable("source", sourceImageUri)
        if (ready) {
            outState.putInt("degrees", cropView.rotatedDegrees)
            outState.putBoolean("horizontal", cropView.isFlippedHorizontally)
            outState.putBoolean("vertical", cropView.isFlippedVertically)
            outState.putParcelable("rect", cropView.cropRect)
        }
        super.onSaveInstanceState(outState)
    }

    @Composable
    private fun CropEditor() {
        var flipping by remember { mutableStateOf(false) }
        // The source image is an editing surface, never a glass sample.
        FuyaoScaffold(safeToRecord = false, topBar = {
            FuyaoTopAppBar(stringResource(R.string.crop), back = { onBackPressedDispatcher.onBackPressed() },
                fixed = true, titleModifier = Modifier, actions = {
                    FuyaoToolbarAction(ImageVector.vectorResource(R.drawable.ic_ms_rotate_right),
                        stringResource(R.string.rotate), { cropView.rotateImage(90) }, enabled = ready)
                    Box {
                        FuyaoToolbarAction(ImageVector.vectorResource(R.drawable.ic_ms_flip),
                            stringResource(R.string.flip), { flipping = true }, enabled = ready)
                        FuyaoDropdownMenu(flipping, { flipping = false }, listOf(
                            AppDropdownItem(stringResource(R.string.flip_vertically)) {
                                flipping = false
                                cropView.flipImageVertically()
                            },
                            AppDropdownItem(stringResource(R.string.flip_horizontally)) {
                                flipping = false
                                cropView.flipImageHorizontally()
                            }
                        ))
                    }
                    FuyaoToolbarAction(AppSymbol.Check, stringResource(R.string.crop), ::onCropImage, enabled = ready)
                })
        }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                AndroidView(factory = { cropView }, modifier = Modifier.fillMaxSize())
                if (!ready) FuyaoCircularProgress()
            }
        }
    }

    private fun onCropImage() {
        if (!ready) return
        ready = false
        var temporary: File? = null
        try {
            val bitmap = checkNotNull(cropView.getCroppedImage(
                reqWidth = cropOption.width,
                reqHeight = cropOption.height,
                options = CropImageView.RequestSizeOptions.RESIZE_INSIDE,
            ))
            val tempOutFile = File.createTempFile("cropped", ".png", cacheDir)
            temporary = tempOutFile
            tempOutFile.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val success = CropResult.Success(
                rect = cropView.cropRect!!,
                rotation = cropView.rotatedDegrees,
                file = tempOutFile,
                srcUri = sourceImageUri
            )
            setResult(RESULT_OK, Intent().putExtra(CROP_RESULT, success))
        } catch (_: Exception) {
            temporary?.delete()
            toast(R.string.exception_theme_cropped_image)
            setResult(RESULT_CANCELED)
        }
        finish()
    }
}
