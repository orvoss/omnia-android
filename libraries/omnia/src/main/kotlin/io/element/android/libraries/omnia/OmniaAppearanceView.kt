/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.dialogs.TextFieldDialog
import io.element.android.libraries.designsystem.theme.OmniaAppearance
import io.element.android.libraries.designsystem.theme.OmniaAppearanceSettings
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Switch
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.messageFromMeBackground
import io.element.android.libraries.designsystem.theme.messageFromOtherBackground

/** The colours the owner can pick in Settings → Colours and chat style. */
enum class OmniaColorSlot(
    @StringRes val title: Int,
    @StringRes val description: Int?,
    val presets: List<Long>,
) {
    Accent(R.string.omnia_appearance_accent, R.string.omnia_appearance_accent_description, BRIGHT_COLOURS),
    MyBubble(R.string.omnia_appearance_my_bubble, R.string.omnia_appearance_my_bubble_description, BRIGHT_COLOURS),
    OtherBubble(
        R.string.omnia_appearance_other_bubble,
        null,
        listOf(0xFF262628, 0xFF2C2C2E, 0xFF3A3A3C, 0xFF1F2937, 0xFF2E1065, 0xFF0C4A6E, 0xFFE5E5EA, 0xFFF2F2F7, 0xFFEDE9FE),
    ),
    DarkBackground(
        R.string.omnia_appearance_dark_background,
        null,
        listOf(0xFF000000, 0xFF0B0B0F, 0xFF121212, 0xFF101826, 0xFF17132A, 0xFF0F1A14),
    ),
    LightBackground(
        R.string.omnia_appearance_light_background,
        null,
        listOf(0xFFFFFFFF, 0xFFF7F7F8, 0xFFF2F2F7, 0xFFF5F3FF, 0xFFF0F9FF, 0xFFFFF7ED),
    );

    fun get(settings: OmniaAppearanceSettings): Color? = when (this) {
        Accent -> settings.accent
        MyBubble -> settings.myBubble
        OtherBubble -> settings.otherBubble
        DarkBackground -> settings.darkBackground
        LightBackground -> settings.lightBackground
    }

    fun set(settings: OmniaAppearanceSettings, color: Color?): OmniaAppearanceSettings = when (this) {
        Accent -> settings.copy(accent = color)
        MyBubble -> settings.copy(myBubble = color)
        OtherBubble -> settings.copy(otherBubble = color)
        DarkBackground -> settings.copy(darkBackground = color)
        LightBackground -> settings.copy(lightBackground = color)
    }
}

private val BRIGHT_COLOURS = listOf(
    0xFF8B5CF6,
    0xFF6366F1,
    0xFF0A84FF,
    0xFF0EA5E9,
    0xFF14B8A6,
    0xFF22C55E,
    0xFFEAB308,
    0xFFF97316,
    0xFFEF4444,
    0xFFEC4899,
    0xFF6B7280,
)

/** "#RRGGBB" (or "RRGGBB", or "#AARRGGBB") to a colour, or null. */
fun parseOmniaHexColor(text: String): Color? {
    val hex = text.trim().removePrefix("#")
    if (hex.length != 6 && hex.length != 8) return null
    val value = hex.toLongOrNull(16) ?: return null
    return Color(if (hex.length == 6) value or 0xFF000000 else value)
}

fun Color.toOmniaHex(): String = "#%06X".format(toArgb() and 0xFFFFFF)

/**
 * Omnia: Settings → Colours and chat style. Every change applies straight away (and is saved on this phone): a VS Code
 * theme ([OmniaThemeSection]), the accent, both message bubbles, the backgrounds, and whether messages show their time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaAppearanceDialog(
    onDismiss: () -> Unit,
    syncedThemes: OmniaSyncedThemes? = null,
    // Light, dark or the system's: Settings' theme choices, shown first (Settings has one Appearance row for both).
    modeOptions: List<OmniaModeOption> = emptyList(),
) {
    val context = LocalContext.current
    val settings = OmniaAppearance.current
    fun update(change: (OmniaAppearanceSettings) -> OmniaAppearanceSettings) {
        OmniaAppearance.save(context, change(OmniaAppearance.current))
    }
    var customSlot by remember { mutableStateOf<OmniaColorSlot?>(null) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ElementTheme.colors.bgCanvasDefault)
        ) {
            TopAppBar(
                titleStr = stringResource(R.string.omnia_appearance_title),
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(imageVector = CompoundIcons.Close(), contentDescription = null)
                    }
                },
                actions = {
                    TextButton(
                        text = stringResource(R.string.omnia_appearance_reset),
                        onClick = { update { OmniaAppearanceSettings() } },
                    )
                },
            )
            // Sticky compact live chat preview pinned above the controls so changes are visible in real time.
            AppearancePreview(showTimes = settings.showMessageTimes)
            HorizontalDivider(thickness = 0.5.dp, color = ElementTheme.colors.borderDisabled.copy(alpha = 0.5f))
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(top = 8.dp, bottom = 24.dp)
            ) {
                if (modeOptions.isNotEmpty()) {
                    OmniaModeSegmentedBar(modeOptions = modeOptions)
                }
                if (syncedThemes != null) OmniaThemeSection(syncedThemes)
                OmniaSettingsGroup {
                    OmniaColorSlot.entries.forEach { slot ->
                        ColorSlotRow(
                            slot = slot,
                            selected = slot.get(settings),
                            onPick = { color -> update { slot.set(it, color) } },
                            onCustom = { customSlot = slot },
                        )
                    }
                }
                val reactionAnimation by OmniaReactionAnimationSettings.style.collectAsState()
                val layoutStyle by OmniaLayoutStyleSettings.style.collectAsState()
                OmniaSettingsGroup {
                    OmniaSettingsRow(
                        title = stringResource(R.string.omnia_appearance_show_times),
                        summary = stringResource(R.string.omnia_appearance_show_times_description),
                        icon = CompoundIcons.Time(),
                        color = OmniaSettingsStyle.Blue,
                        trailing = {
                            Switch(
                                checked = settings.showMessageTimes,
                                onCheckedChange = { checked -> update { it.copy(showMessageTimes = checked) } },
                            )
                        },
                        onClick = { update { it.copy(showMessageTimes = !it.showMessageTimes) } },
                    )
                    OmniaSettingsRow(
                        title = stringResource(R.string.omnia_appearance_google_reactions),
                        summary = stringResource(R.string.omnia_appearance_google_reactions_description),
                        icon = CompoundIcons.Reaction(),
                        color = OmniaSettingsStyle.Amber,
                        trailing = {
                            Switch(
                                checked = reactionAnimation == OmniaReactionAnimation.Google,
                                onCheckedChange = { checked ->
                                    OmniaReactionAnimationSettings.set(
                                        context,
                                        if (checked) OmniaReactionAnimation.Google else OmniaReactionAnimation.Classic,
                                    )
                                },
                            )
                        },
                        onClick = {
                            val next = if (reactionAnimation == OmniaReactionAnimation.Google) OmniaReactionAnimation.Classic else OmniaReactionAnimation.Google
                            OmniaReactionAnimationSettings.set(context, next)
                        },
                    )
                    OmniaSettingsRow(
                        title = stringResource(R.string.omnia_appearance_clean_layout),
                        summary = stringResource(R.string.omnia_appearance_clean_layout_description),
                        icon = CompoundIcons.Chat(),
                        color = OmniaSettingsStyle.Purple,
                        trailing = {
                            Switch(
                                checked = layoutStyle == OmniaLayoutStyle.Clean,
                                onCheckedChange = { checked ->
                                    OmniaLayoutStyleSettings.set(
                                        context,
                                        if (checked) OmniaLayoutStyle.Clean else OmniaLayoutStyle.Beeper,
                                    )
                                },
                            )
                        },
                        onClick = {
                            val next = if (layoutStyle == OmniaLayoutStyle.Clean) OmniaLayoutStyle.Beeper else OmniaLayoutStyle.Clean
                            OmniaLayoutStyleSettings.set(context, next)
                        },
                    )
                }
            }
        }

        customSlot?.let { slot ->
            TextFieldDialog(
                title = stringResource(slot.title),
                value = slot.get(settings)?.toOmniaHex().orEmpty(),
                placeholder = "#8B5CF6",
                label = stringResource(R.string.omnia_appearance_custom),
                validation = { it != null && parseOmniaHexColor(it) != null },
                onValidationErrorMessage = stringResource(R.string.omnia_appearance_custom_error),
                onSubmit = { text ->
                    parseOmniaHexColor(text)?.let { color -> update { slot.set(it, color) } }
                    customSlot = null
                },
                onDismissRequest = { customSlot = null },
            )
        }
    }
}

@Composable
private fun OmniaModeSegmentedBar(modeOptions: List<OmniaModeOption>) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(shape)
            .background(ElementTheme.colors.bgSubtleSecondary)
            .border(0.5.dp, ElementTheme.colors.borderDisabled.copy(alpha = 0.6f), shape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        modeOptions.forEach { option ->
            val pillShape = RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(pillShape)
                    .background(if (option.selected) ElementTheme.colors.bgAccentRest.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable(onClick = option.onSelect),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = option.label,
                    style = if (option.selected) ElementTheme.typography.fontBodyMdMedium else ElementTheme.typography.fontBodyMdRegular,
                    color = if (option.selected) ElementTheme.colors.textActionAccent else ElementTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AppearancePreview(showTimes: Boolean) {
    val colors = ElementTheme.colors
    val myBubble = colors.messageFromMeBackground
    val otherBubble = colors.messageFromOtherBackground
    val myText = if (myBubble.luminance() > 0.5f) Color.Black else Color.White
    val quoteBg = if (myBubble.luminance() > 0.5f) Color.Black.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.14f)
    Column(
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.bgCanvasDefault)
            .border(0.5.dp, colors.borderDisabled.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PreviewBubble(
            text = stringResource(R.string.omnia_appearance_preview_other),
            bubble = otherBubble,
            isMine = false,
            time = if (showTimes) "4:52 PM" else null,
        )
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Column(
                modifier = Modifier
                    .widthIn(max = 260.dp)
                    .background(myBubble, RoundedCornerShape(16.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(quoteBg)
                        .drawBehind {
                            drawRect(myText.copy(alpha = 0.75f), topLeft = Offset.Zero, size = Size(3.dp.toPx(), size.height))
                        }
                        .padding(start = 8.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.omnia_appearance_preview_sender),
                        style = ElementTheme.typography.fontBodyXsMedium,
                        color = myText,
                        maxLines = 1,
                    )
                    Text(
                        text = stringResource(R.string.omnia_appearance_preview_reply),
                        style = ElementTheme.typography.fontBodyXsRegular,
                        color = myText.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = stringResource(R.string.omnia_appearance_preview_mine),
                        color = myText,
                        style = ElementTheme.typography.fontBodyMdRegular,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                    if (showTimes) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "4:54 PM",
                            color = myText.copy(alpha = 0.7f),
                            style = ElementTheme.typography.fontBodyXsRegular,
                        )
                    }
                }
            }
        }
        Text(
            text = stringResource(R.string.omnia_appearance_preview_link),
            color = colors.textActionAccent,
            style = ElementTheme.typography.fontBodyXsMedium,
            modifier = Modifier.padding(start = 2.dp),
        )
    }
}

@Composable
private fun PreviewBubble(text: String, bubble: Color, isMine: Boolean, time: String? = null) {
    val contentColor = if (bubble.luminance() > 0.5f) Color.Black else Color.White
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (isMine) Alignment.CenterEnd else Alignment.CenterStart) {
        Row(
            modifier = Modifier
                .background(bubble, RoundedCornerShape(16.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = text,
                color = contentColor,
                style = ElementTheme.typography.fontBodyMdRegular,
            )
            if (time != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = time,
                    color = contentColor.copy(alpha = 0.65f),
                    style = ElementTheme.typography.fontBodyXsRegular,
                )
            }
        }
    }
}

@Composable
private fun ColorSlotRow(
    slot: OmniaColorSlot,
    selected: Color?,
    onPick: (Color?) -> Unit,
    onCustom: () -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(
            text = stringResource(slot.title),
            style = ElementTheme.typography.fontBodyLgMedium,
            color = ElementTheme.colors.textPrimary,
        )
        slot.description?.let {
            Text(
                text = stringResource(it),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
        Row(
            modifier = Modifier
                .padding(top = 8.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextChip(text = stringResource(R.string.omnia_appearance_default), isSelected = selected == null, onClick = { onPick(null) })
            slot.presets.forEach { argb ->
                val color = Color(argb)
                Swatch(color = color, isSelected = selected == color, onClick = { onPick(color) })
            }
            val isCustom = selected != null && slot.presets.none { Color(it) == selected }
            if (isCustom) {
                Swatch(color = selected!!, isSelected = true, onClick = onCustom)
            }
            TextChip(text = "#", isSelected = false, onClick = onCustom)
        }
    }
}

@Composable
private fun Swatch(color: Color, isSelected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(color)
            .border(
                width = if (isSelected) 3.dp else 1.dp,
                color = if (isSelected) ElementTheme.colors.textPrimary else ElementTheme.colors.separatorPrimary,
                shape = CircleShape,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (isSelected) {
            Icon(
                imageVector = CompoundIcons.Check(),
                contentDescription = null,
                tint = if (color.luminance() > 0.5f) Color.Black else Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun TextChip(text: String, isSelected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(CircleShape)
            .border(
                width = if (isSelected) 3.dp else 1.dp,
                color = if (isSelected) ElementTheme.colors.textPrimary else ElementTheme.colors.separatorPrimary,
                shape = CircleShape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = ElementTheme.typography.fontBodyMdMedium, color = ElementTheme.colors.textPrimary)
    }
}

/** One of Settings' light/dark/system choices, for [OmniaAppearanceDialog]. */
data class OmniaModeOption(val label: String, val selected: Boolean, val onSelect: () -> Unit)
