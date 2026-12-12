/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.dialogs.ListDialog
import io.element.android.libraries.designsystem.components.dialogs.ListOption
import io.element.android.libraries.designsystem.components.dialogs.SingleSelectionDialog
import io.element.android.libraries.designsystem.components.list.TextFieldListItem
import io.element.android.libraries.designsystem.theme.OmniaAppearance
import io.element.android.libraries.designsystem.theme.OmniaThemeRoles
import io.element.android.libraries.designsystem.theme.OmniaVsCodeColors
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Omnia: the Theme section of Settings → Colours and chat style, a grid of cards like T3 Code's theme picker, each
 * previewing its colours as orbs ([ThemeCard]): omnia's own colours, the themes that come with omnia
 * ([OmniaBuiltInThemes]: T3 Code mobile's, then Dracula PyCharm), the VS Code themes imported on any device ([OmniaSyncedThemes]) and the selected one if it isn't listed, an Import
 * card (a theme's `.json` or an extension's `.vsix`, e.g. from Open VSX); hold an imported theme to remove it (from every device).
 * Below them, "Save as a new theme…" ([OmniaSaveThemeDialog]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun OmniaThemeSection(syncedThemes: OmniaSyncedThemes) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember { OmniaThemeLibrary(context) }
    val themes by syncedThemes.themes.collectAsState()
    val builtIn = remember { OmniaBuiltInThemes.all(context) }
    var choices by remember { mutableStateOf<List<OmniaVsCodeColors>?>(null) }
    var removing by remember { mutableStateOf<OmniaVsCodeColors?>(null) }
    var failure by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    val selected = OmniaAppearance.current.theme

    fun select(theme: OmniaVsCodeColors?) {
        OmniaAppearance.save(context, OmniaAppearance.current.copy(theme = theme))
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val read = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        // One byte over the limit tells read() it's too large.
                        input.readNBytesCompat(OmniaVsCodeThemes.MAX_BYTES + 1)
                    } ?: ByteArray(0)
                    OmniaThemeLibrary.read(bytes, name)
                }.onFailure { Timber.w(it, "Could not import a theme") }.getOrDefault(emptyList())
            }
            if (read.isEmpty()) {
                failure = R.string.omnia_theme_import_failed
                return@launch
            }
            // The synced list is what's shown; the library keeps each theme's full file on this phone.
            val saved = syncedThemes.import(read)
            if (saved.isFailure) {
                failure = if (saved.exceptionOrNull() is OmniaTooManyThemesException) R.string.omnia_theme_limit else R.string.omnia_theme_sync_failed
                return@launch
            }
            withContext(Dispatchers.IO) { read.filterNot(OmniaBuiltInThemes::isBuiltIn).forEach(library::add) }
            when (read.size) {
                1 -> select(read.single())
                else -> choices = read
            }
        }
    }

    // The selected theme may not be in the synced list (and isn't built in): it's still offered.
    val imported = themes.filterNot(OmniaBuiltInThemes::isBuiltIn).sortedBy { it.name.lowercase() }
    val synced = selected?.takeIf { s -> !OmniaBuiltInThemes.isBuiltIn(s) && imported.none { it.name == s.name.trim() } }
    val defaultColors = omniaSemanticColorsFor(OmniaAppearance.current.copy(theme = null))
    val cards = buildList<@Composable (Modifier) -> Unit> {
        add { modifier ->
            ThemeCard(
                name = stringResource(R.string.omnia_theme_default),
                orbs = listOf(
                    OrbColors(defaultColors.light.bgCanvasDefault, defaultColors.light.bgAccentRest, defaultColors.light.bgSubtleSecondary, isDark = false),
                    OrbColors(defaultColors.dark.bgCanvasDefault, defaultColors.dark.bgAccentRest, defaultColors.dark.bgSubtleSecondary, isDark = true),
                ),
                isSelected = selected == null,
                onClick = { select(null) },
                modifier = modifier,
            )
        }
        (builtIn + listOfNotNull(synced) + imported).forEach { theme ->
            add { modifier ->
                ThemeCard(
                    name = theme.name,
                    orbs = listOfNotNull(theme.orbColors(), theme.dark?.orbColors()),
                    isSelected = selected?.name == theme.name,
                    onClick = { select(theme) },
                    onLongClick = if (OmniaBuiltInThemes.isBuiltIn(theme)) null else ({ removing = theme }),
                    modifier = modifier,
                )
            }
        }
        add { modifier ->
            ThemeCard(
                name = stringResource(R.string.omnia_theme_import),
                orbs = emptyList(),
                isSelected = false,
                onClick = { importer.launch(arrayOf("*/*")) },
                modifier = modifier,
            )
        }
    }

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(
            text = stringResource(R.string.omnia_theme_title),
            style = ElementTheme.typography.fontBodyLgMedium,
            color = ElementTheme.colors.textPrimary,
        )
        Text(
            text = stringResource(R.string.omnia_theme_description),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
        )
        Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            cards.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { card -> card(Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        // Omnia: the theme in use with the colours picked below, as a new synced theme (OmniaSavedTheme).
        OutlinedButton(
            text = stringResource(R.string.omnia_theme_save),
            onClick = { saving = true },
            enabled = OmniaSavedTheme.hasThemeToSave(OmniaAppearance.current),
            size = ButtonSize.Medium,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
        )
    }

    if (saving) {
        OmniaSaveThemeDialog(
            listed = themes,
            onSave = { name ->
                saving = false
                val current = OmniaAppearance.current
                val saved = OmniaSavedTheme.of(current, name.trim())
                scope.launch {
                    val result = syncedThemes.import(listOf(saved))
                    if (result.isFailure) {
                        failure = if (result.exceptionOrNull() is OmniaTooManyThemesException) R.string.omnia_theme_limit else R.string.omnia_theme_sync_failed
                        return@launch
                    }
                    OmniaAppearance.save(context, OmniaSavedTheme.selecting(OmniaAppearance.current, saved))
                }
            },
            onDismiss = { saving = false },
        )
    }

    choices?.let { list ->
        // A .vsix with several themes (all imported): which to use now.
        SingleSelectionDialog(
            title = stringResource(R.string.omnia_theme_pick),
            options = list.map { ListOption(title = it.name) }.toImmutableList(),
            onSelectOption = { index ->
                select(list[index])
                choices = null
            },
            onDismissRequest = { choices = null },
        )
    }
    removing?.let { theme ->
        ConfirmationDialog(
            content = stringResource(R.string.omnia_theme_remove, theme.name),
            submitText = stringResource(R.string.omnia_theme_remove_action),
            onSubmitClick = {
                scope.launch {
                    syncedThemes.remove(theme.name)
                    withContext(Dispatchers.IO) { library.remove(theme.name) }
                }
                if (selected?.name?.trim() == theme.name.trim()) select(null)
                removing = null
            },
            onDismiss = { removing = null },
        )
    }
    failure?.let { message ->
        ErrorDialog(content = stringResource(message, OmniaSyncedThemes.MAX_THEMES), onSubmit = { failure = null })
    }
}

/** The colours of one orb: a theme's background, accent and a third colour for depth. */
private data class OrbColors(val canvas: Color, val accent: Color, val tint: Color, val isDark: Boolean)

private fun OmniaVsCodeColors.orbColors(): OrbColors {
    val roles = roles
    val tint = listOf(roles.link, roles.sidebar, roles.widget).firstOrNull { OmniaThemeRoles.contrast(it, roles.canvas) >= 1.3f && it != roles.accent }
        ?: roles.otherBubble
    return OrbColors(canvas = roles.canvas, accent = roles.accent, tint = tint, isDark = isDark)
}

/**
 * Omnia: a theme in T3 Code's theme picker style: a rounded card with the theme's colours as orbs (two for a theme that
 * follows the light/dark setting, omnia's own and T3 Code's, each badged with its mode; one for a VS Code theme, which
 * has one mode), and
 * its name. The selected one's orbs are ringed in the accent. No orbs: the Import card, with a "+".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThemeCard(
    name: String,
    orbs: List<OrbColors>,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = ElementTheme.colors
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.bgSubtleSecondary)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (orbs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, colors.borderInteractivePrimary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(imageVector = CompoundIcons.Plus(), contentDescription = null, tint = colors.iconPrimary)
                }
            } else {
                orbs.forEach { orb -> ThemeOrb(orb = orb, isSelected = isSelected, showMode = true) }
            }
        }
        Text(
            text = name,
            modifier = Modifier.padding(top = 10.dp),
            style = ElementTheme.typography.fontBodyLgMedium,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A sphere in the theme's colours: its background lit from the top left, the accent pooling at the bottom right. */
@Composable
private fun ThemeOrb(orb: OrbColors, isSelected: Boolean, showMode: Boolean) {
    val ring = ElementTheme.colors.bgAccentRest
    val outline = ElementTheme.colors.borderDisabled
    Box(modifier = Modifier.size(64.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2, size.height / 2)
            if (isSelected) drawCircle(color = ring, radius = size.minDimension / 2, style = Stroke(width = 3.dp.toPx()))
            val radius = size.minDimension / 2 - 8.dp.toPx()
            val diameter = radius * 2
            val topLeft = Offset(center.x - radius, center.y - radius)
            drawCircle(color = orb.canvas, radius = radius, center = center)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orb.accent, orb.accent.copy(alpha = 0f)),
                    center = topLeft + Offset(diameter * 0.72f, diameter * 0.78f),
                    radius = diameter * 0.62f,
                ),
                radius = radius,
                center = center,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orb.tint.copy(alpha = 0.85f), orb.tint.copy(alpha = 0f)),
                    center = topLeft + Offset(diameter * 0.85f, diameter * 0.2f),
                    radius = diameter * 0.45f,
                ),
                radius = radius,
                center = center,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = if (orb.isDark) 0.28f else 0.75f), Color.White.copy(alpha = 0f)),
                    center = topLeft + Offset(diameter * 0.3f, diameter * 0.25f),
                    radius = diameter * 0.5f,
                ),
                radius = radius,
                center = center,
            )
            drawCircle(color = outline, radius = radius, center = center, style = Stroke(width = 1.dp.toPx()))
        }
        if (showMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 4.dp, bottom = 4.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1B1B1D))
                    .border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (orb.isDark) {
                    Icon(imageVector = CompoundIcons.DarkMode(), contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                } else {
                    SunIcon(modifier = Modifier.size(12.dp))
                }
            }
        }
    }
}

/** A small sun (Compound has no light mode icon). */
@Composable
private fun SunIcon(modifier: Modifier) {
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2, size.height / 2)
        val stroke = size.minDimension * 0.1f
        drawCircle(color = Color.White, radius = size.minDimension * 0.2f, center = center, style = Stroke(width = stroke))
        repeat(8) { i ->
            val angle = Math.toRadians(i * 45.0)
            val direction = Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
            drawLine(
                color = Color.White,
                start = center + direction * (size.minDimension * 0.34f),
                end = center + direction * (size.minDimension * 0.46f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (out.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

/**
 * Omnia: asks for the name of the theme "Save as a new theme…" makes. Offers "<theme> (my colours)" or "My colours";
 * refuses a blank name, "omnia" and the names of themes that come with omnia; says "Replace" when a listed theme has it.
 */
@Composable
private fun OmniaSaveThemeDialog(
    listed: List<OmniaVsCodeColors>,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val myColours = stringResource(R.string.omnia_theme_save_default_omnia)
    val themeWithMyColours = stringResource(R.string.omnia_theme_save_default)
    var name by remember {
        val initial = OmniaSavedTheme.defaultName(OmniaAppearance.current, myColours) { themeWithMyColours.format(it) }
        mutableStateOf(TextFieldValue(initial, selection = TextRange(0, initial.length)))
    }
    val problem = OmniaSavedTheme.nameProblem(name.text)
    val replaces = problem == null && listed.any { it.name.trim() == name.text.trim() }
    val focusRequester = remember { FocusRequester() }
    ListDialog(
        title = stringResource(R.string.omnia_theme_save_title),
        subtitle = stringResource(R.string.omnia_theme_save_description),
        onSubmit = { onSave(name.text) },
        onDismissRequest = onDismiss,
        enabled = problem == null,
        submitText = stringResource(if (replaces) R.string.omnia_theme_save_replace else R.string.omnia_theme_save_action),
    ) {
        item {
            TextFieldListItem(
                placeholder = myColours,
                label = stringResource(R.string.omnia_theme_save_label),
                text = name,
                onTextChange = { name = it },
                error = when (problem) {
                    OmniaSavedThemeNameProblem.Blank -> stringResource(R.string.omnia_theme_save_name_blank)
                    OmniaSavedThemeNameProblem.BuiltIn -> stringResource(R.string.omnia_theme_save_name_built_in)
                    null -> null
                },
                supportingText = if (replaces) stringResource(R.string.omnia_theme_save_replaces) else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (problem == null) onSave(name.text) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        }
    }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
}
