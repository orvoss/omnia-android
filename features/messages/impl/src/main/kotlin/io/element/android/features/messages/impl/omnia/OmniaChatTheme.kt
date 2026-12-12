/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import coil3.compose.AsyncImage
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.ProvideCompoundColors
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.androidutils.bitmap.rotateToExifMetadataOrientation
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.LocalOmniaChatBubbleColors
import io.element.android.libraries.designsystem.theme.OmniaChatBubbleColors
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Slider
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TextFieldValidity
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrixmedia.api.MediaRequestData
import io.element.android.libraries.omnia.OmniaChatPalette
import io.element.android.libraries.omnia.OmniaChatTheme
import io.element.android.libraries.omnia.OmniaChatThemes
import io.element.android.libraries.omnia.withAccent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: a chat's theme (Google Messages' chat themes), from the chat's ⋮ menu. */
@Immutable
data class OmniaChatThemeState(
    /** null: omnia's own colours. */
    val theme: OmniaChatTheme?,
    /** A photo is being uploaded. */
    val uploading: Boolean,
    val eventSink: (OmniaChatThemeEvent) -> Unit,
)

sealed interface OmniaChatThemeEvent {
    data class SetColor(val color: Int) : OmniaChatThemeEvent
    data class SetPhoto(val photo: OmniaWallpaperPick) : OmniaChatThemeEvent

    /** How much the photo is dimmed, 0f..0.6f. */
    data class SetDim(val dim: Float) : OmniaChatThemeEvent
    data object Reset : OmniaChatThemeEvent
}

/** A picked photo, ready to upload: a JPEG and the colour its theme is made from. */
class OmniaWallpaperPick(val jpeg: ByteArray, val color: Int)

/** The chat's theme, kept per chat ([roomId], a merged chat's main room) in [themes]. Changes run in [scope] (the session's). */
@Composable
internal fun presentOmniaChatTheme(themes: OmniaChatThemes, roomId: RoomId, scope: CoroutineScope): OmniaChatThemeState {
    val all by themes.themes.collectAsState()
    var uploading by remember { mutableStateOf(false) }
    return OmniaChatThemeState(
        theme = all[roomId],
        uploading = uploading,
        eventSink = { event ->
            when (event) {
                is OmniaChatThemeEvent.SetColor -> scope.launch {
                    themes.setColor(roomId, event.color).onFailure { Timber.w(it, "Could not save the chat theme") }
                }
                is OmniaChatThemeEvent.SetPhoto -> scope.launch {
                    uploading = true
                    themes.setPhoto(roomId, event.photo.color, "image/jpeg", event.photo.jpeg)
                        .onFailure { Timber.w(it, "Could not save the chat's photo theme") }
                    uploading = false
                }
                is OmniaChatThemeEvent.SetDim -> scope.launch {
                    themes.setDim(roomId, event.dim).onFailure { Timber.w(it, "Could not save the chat photo's dim") }
                }
                OmniaChatThemeEvent.Reset -> scope.launch {
                    themes.reset(roomId).onFailure { Timber.w(it, "Could not reset the chat theme") }
                }
            }
        },
    )
}

/**
 * The chat screen in its theme: bubbles ([LocalOmniaChatBubbleColors]), accent and background from the theme's
 * [OmniaChatPalette] for the current mode, and its photo, if any, behind everything ([content] must leave its
 * background see-through where the photo should show: [omniaChatContainerColor]).
 */
@Composable
fun OmniaChatThemed(state: OmniaChatThemeState?, content: @Composable () -> Unit) {
    val theme = state?.theme
    if (theme == null) {
        content()
        return
    }
    val colors = ElementTheme.colors
    val palette = remember(theme.color, colors.isLight) { OmniaChatPalette.from(theme.color, isDark = !colors.isLight) }
    val themedColors = remember(colors, palette) {
        colors.withAccent(palette.accent, isLight = colors.isLight).copy(bgCanvasDefault = palette.background)
    }
    Box(Modifier.fillMaxSize().background(palette.background)) {
        theme.wallpaper?.let { wallpaper ->
            AsyncImage(
                model = MediaRequestData(MediaSource(wallpaper), MediaRequestData.Kind.Content),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (theme.dim > 0f) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = theme.dim.coerceIn(0f, 0.6f))))
            }
        }
        val materialColors = MaterialTheme.colorScheme.copy(
            primary = palette.accent,
            background = palette.background,
            surface = themedColors.bgSubtleSecondary,
        )
        MaterialTheme(colorScheme = materialColors) {
            ProvideCompoundColors(themedColors) {
                CompositionLocalProvider(
                    LocalOmniaChatBubbleColors provides OmniaChatBubbleColors(myBubble = palette.myBubble, otherBubble = palette.otherBubble),
                    content = content,
                )
            }
        }
    }
}

/** The chat screen's background over [OmniaChatThemed]: see-through when the theme has a photo. */
@Composable
fun omniaChatContainerColor(state: OmniaChatThemeState?): Color =
    if (state?.theme?.wallpaper != null) Color.Transparent else ElementTheme.colors.bgCanvasDefault

/** The theme picker: omnia's colours, the preset colours and a photo of the user's own. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun OmniaChatThemeSheet(state: OmniaChatThemeState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // (Not in previews, which have no activity result registry.)
    val photoPicker = if (LocalInspectionMode.current) {
        null
    } else {
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                scope.launch { readOmniaWallpaper(context, uri)?.let { state.eventSink(OmniaChatThemeEvent.SetPhoto(it)) } }
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, scrollable = false) {
        val theme = state.theme
        // The photo's dim follows the slider while it is dragged, and is saved when it is let go.
        var sliderDim by remember(theme?.dim) { mutableFloatStateOf(theme?.dim ?: 0f) }
        var customHex by remember { mutableStateOf("") }
        var customHexInvalid by remember { mutableStateOf(false) }
        fun applyCustomHex() {
            val color = OmniaChatThemes.parseColor(customHex)
            if (color != null) {
                customHexInvalid = false
                state.eventSink(OmniaChatThemeEvent.SetColor(color))
            } else {
                customHexInvalid = true
            }
        }
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(OmniaR.string.omnia_chat_theme), style = ElementTheme.typography.fontHeadingSmMedium)
            OmniaChatThemePreview(if (theme?.wallpaper != null) theme.copy(dim = sliderDim) else theme)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // omnia's own colours.
                ThemeSwatch(
                    color = ElementTheme.colors.bgSubtleSecondary,
                    selected = state.theme == null,
                    label = stringResource(OmniaR.string.omnia_chat_theme_default),
                    onClick = { state.eventSink(OmniaChatThemeEvent.Reset) },
                ) {
                    Icon(CompoundIcons.Close(), contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(20.dp))
                }
                OmniaChatThemes.PRESETS.forEach { preset ->
                    ThemeSwatch(
                        color = Color(preset),
                        selected = state.theme?.wallpaper == null && state.theme?.color == preset,
                        label = null,
                        onClick = { state.eventSink(OmniaChatThemeEvent.SetColor(preset)) },
                    )
                }
                ThemeSwatch(
                    color = ElementTheme.colors.bgSubtleSecondary,
                    selected = state.theme?.wallpaper != null,
                    label = stringResource(OmniaR.string.omnia_chat_theme_photo),
                    onClick = { photoPicker?.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                ) {
                    if (state.uploading) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(CompoundIcons.Image(), contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(20.dp))
                    }
                }
            }
            // A colour of the user's own, as #RRGGBB.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(OmniaR.string.omnia_chat_theme_custom_color),
                    style = ElementTheme.typography.fontBodyMdMedium,
                    color = ElementTheme.colors.textPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    val parsed = OmniaChatThemes.parseColor(customHex)
                    Box(
                        Modifier
                            .padding(top = 12.dp)
                            .size(28.dp)
                            .clip(CircleShape)
                            .border(1.dp, ElementTheme.colors.borderDisabled, CircleShape)
                            .background(parsed?.let { Color(it) } ?: ElementTheme.colors.bgSubtleSecondary),
                    )
                    TextField(
                        value = customHex,
                        onValueChange = {
                            customHex = it.take(CUSTOM_HEX_MAX_LENGTH)
                            customHexInvalid = false
                        },
                        modifier = Modifier.weight(1f),
                        placeholder = stringResource(OmniaR.string.omnia_chat_theme_custom_hint),
                        supportingText = if (customHexInvalid) stringResource(OmniaR.string.omnia_appearance_custom_error) else null,
                        validity = if (customHexInvalid) TextFieldValidity.Invalid else TextFieldValidity.None,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { applyCustomHex() }),
                    )
                    TextButton(
                        text = stringResource(OmniaR.string.omnia_chat_theme_custom_apply),
                        onClick = { applyCustomHex() },
                        size = ButtonSize.Medium,
                    )
                }
            }
            // How dark the photo is, so messages stay readable over it.
            if (theme?.wallpaper != null) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(OmniaR.string.omnia_chat_theme_photo_dim),
                            style = ElementTheme.typography.fontBodyMdMedium,
                            color = ElementTheme.colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            stringResource(OmniaR.string.omnia_chat_theme_photo_dim_value, (sliderDim * 100).roundToInt()),
                            style = ElementTheme.typography.fontBodyMdRegular,
                            color = ElementTheme.colors.textSecondary,
                        )
                    }
                    Slider(
                        value = sliderDim,
                        onValueChange = { sliderDim = it },
                        valueRange = 0f..OmniaChatThemes.MAX_DIM,
                        steps = DIM_SLIDER_STEPS,
                        onValueChangeFinish = { state.eventSink(OmniaChatThemeEvent.SetDim(sliderDim)) },
                    )
                }
            }
        }
    }
}

/** `#RRGGBB`. */
private const val CUSTOM_HEX_MAX_LENGTH = 7

/** 0 to 60% in steps of 5%. */
private const val DIM_SLIDER_STEPS = 11

@Composable
private fun ThemeSwatch(
    color: Color,
    selected: Boolean,
    label: String?,
    onClick: () -> Unit,
    icon: (@Composable () -> Unit)? = null,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(min = 48.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .border(if (selected) 3.dp else 0.dp, if (selected) ElementTheme.colors.textPrimary else Color.Transparent, CircleShape)
                .padding(if (selected) 5.dp else 0.dp)
                .clip(CircleShape)
                .background(color),
        ) {
            when {
                icon != null -> icon()
                selected -> Icon(CompoundIcons.Check(), contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
        if (label != null) {
            Text(label, style = ElementTheme.typography.fontBodyXsRegular, color = ElementTheme.colors.textSecondary, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Two bubbles on the theme's background (or photo), so the choice can be seen before closing the sheet. */
@Composable
private fun OmniaChatThemePreview(theme: OmniaChatTheme?) {
    val previewState = remember(theme) { OmniaChatThemeState(theme = theme, uploading = false, eventSink = {}) }
    Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(16.dp))) {
        OmniaChatThemed(previewState) {
            val colors = ElementTheme.colors
            val bubbles = LocalOmniaChatBubbleColors.current
            val other = bubbles?.otherBubble ?: colors.bgSubtleSecondary
            val mine = bubbles?.myBubble ?: colors.bgAccentRest
            Column(
                Modifier.fillMaxSize().background(if (theme == null) colors.bgCanvasDefault else Color.Transparent).padding(12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row { PreviewBubble(stringResource(OmniaR.string.omnia_appearance_preview_other), other) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PreviewBubble(stringResource(OmniaR.string.omnia_appearance_preview_mine), mine)
                }
            }
        }
    }
}

@Composable
private fun PreviewBubble(text: String, color: Color) {
    val textColor = if (color.luminance() > 0.5f) Color.Black else Color.White
    Text(
        text,
        color = textColor,
        style = ElementTheme.typography.fontBodyMdRegular,
        modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(color).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

private const val WALLPAPER_MAX_PX = 1600
private const val WALLPAPER_JPEG_QUALITY = 85
private const val SEED_SIZE_PX = 96

/**
 * The picked image at [uri], turned upright by its EXIF orientation, shrunk to about [WALLPAPER_MAX_PX] and encoded as a
 * JPEG, with the colour its theme is made from ([OmniaChatPalette.seedOf] a small copy); null if it can't be read.
 */
internal suspend fun readOmniaWallpaper(context: Context, uri: Uri): OmniaWallpaperPick? = withContext(Dispatchers.IO) {
    try {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= WALLPAPER_MAX_PX) sampleSize *= 2
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sampleSize }) }
            ?: return@withContext null
        val bitmap = decoded.rotateToExifMetadataOrientation(orientation).also { if (it !== decoded) decoded.recycle() }
        val small = Bitmap.createScaledBitmap(bitmap, SEED_SIZE_PX, SEED_SIZE_PX, true)
        val pixels = IntArray(SEED_SIZE_PX * SEED_SIZE_PX).also { small.getPixels(it, 0, SEED_SIZE_PX, 0, 0, SEED_SIZE_PX, SEED_SIZE_PX) }
        if (small !== bitmap) small.recycle()
        val jpeg = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, WALLPAPER_JPEG_QUALITY, out)
            out.toByteArray()
        }
        bitmap.recycle()
        OmniaWallpaperPick(jpeg = jpeg, color = OmniaChatPalette.seedOf(pixels))
    } catch (e: Exception) {
        Timber.w(e, "Could not read the chosen chat theme photo")
        null
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaChatThemePreviewPreview() = ElementPreview {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(8.dp)) {
        OmniaChatThemePreview(null)
        OmniaChatThemes.PRESETS.take(3).forEach { OmniaChatThemePreview(OmniaChatTheme(color = it)) }
    }
}
