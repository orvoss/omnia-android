/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.PasswordVisibilityToggle
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TextFieldValidity
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.omnia.OmniaDisplayKind
import io.element.android.libraries.omnia.OmniaLoginCookies
import io.element.android.libraries.omnia.OmniaLoginFieldType
import io.element.android.libraries.omnia.OmniaLoginInputField
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.qrcode.QrCodeImage
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: a full-screen window that logs in to a network through its bridge, with the bridge's own login steps shown
 * natively (a form, a QR code, a web page). Closing it before the end cancels the login.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaNetworkLoginWindow(state: OmniaNetworkLoginState) {
    val close = { state.eventSink(OmniaNetworkLoginEvent.Close) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            // What a cookies step has found, once all it needs is there; "Done" in the top bar submits it.
            var collected by remember(state.content.stepKey()) { mutableStateOf<Map<String, String>?>(null) }
            Column {
                TopAppBar(
                    titleStr = stringResource(OmniaR.string.omnia_login_title, state.network.displayName),
                    navigationIcon = {
                        IconButton(onClick = close) {
                            Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
                        }
                    },
                    actions = {
                        val cookies = state.content as? OmniaLoginContent.Cookies
                        val values = collected
                        if (cookies != null && values != null && !cookies.submitting) {
                            TextButton(
                                text = stringResource(OmniaR.string.omnia_login_cookies_done),
                                onClick = { state.eventSink(OmniaNetworkLoginEvent.SubmitCookies(values)) },
                            )
                        }
                    },
                )
                OmniaNetworkLoginBody(state, onCollected = { collected = it })
            }
        }
    }
}

/** A key that changes when the step shown does, to forget what the last one collected. */
private fun OmniaLoginContent.stepKey(): Any? = (this as? OmniaLoginContent.Cookies)?.step?.stepId

/** The window's content without the dialog around it (so previews can show it). */
@Composable
internal fun OmniaNetworkLoginBody(state: OmniaNetworkLoginState, onCollected: (Map<String, String>?) -> Unit = {}) {
    val eventSink = state.eventSink
    when (val content = state.content) {
        OmniaLoginContent.Loading -> OmniaLoginSpinner()
        is OmniaLoginContent.Flows -> OmniaFlowPicker(content, eventSink)
        is OmniaLoginContent.Input -> OmniaInputStep(content, eventSink)
        is OmniaLoginContent.Display -> OmniaDisplayStep(state.network, content, eventSink)
        is OmniaLoginContent.Cookies -> OmniaCookiesStep(content, onCollected, eventSink)
        is OmniaLoginContent.Complete -> OmniaCompleteStep(state.network, content, eventSink)
        is OmniaLoginContent.Error -> OmniaErrorStep(content, eventSink)
        OmniaLoginContent.DiscordChoice -> OmniaDiscordChoice(eventSink)
        is OmniaLoginContent.DiscordWeb -> OmniaDiscordWeb(content, eventSink)
        is OmniaLoginContent.DiscordToken -> OmniaDiscordToken(content, eventSink)
    }
}

@Composable
private fun OmniaLoginSpinner() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun OmniaLoginPage(content: @Composable () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        content()
    }
}

@Composable
private fun OmniaInstructions(text: String) {
    if (text.isBlank()) return
    Text(text = text, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textSecondary)
}

@Composable
private fun OmniaFlowPicker(content: OmniaLoginContent.Flows, eventSink: (OmniaNetworkLoginEvent) -> Unit) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(
            text = stringResource(OmniaR.string.omnia_login_choose),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(16.dp),
        )
        content.flows.forEach { flow ->
            ListItem(
                supportingContent = flow.description.takeIf { it.isNotBlank() }?.let { { Text(it) } },
                trailingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.ChevronRight())),
                onClick = { eventSink(OmniaNetworkLoginEvent.SelectFlow(flow.id)) },
            ) {
                Column {
                    Text(flow.name)
                    if (flow.id == content.recommended) {
                        Text(
                            text = stringResource(OmniaR.string.omnia_login_recommended),
                            style = ElementTheme.typography.fontBodySmMedium,
                            color = ElementTheme.colors.textActionAccent,
                        )
                    }
                }
            }
        }
    }
}

/** Why [value] doesn't suit [field], or null. */
@Composable
private fun fieldError(field: OmniaLoginInputField, value: String): String? = when {
    value.isBlank() && !field.optional -> stringResource(OmniaR.string.omnia_login_field_required)
    value.isNotBlank() && !OmniaLoginCookies.matches(field.pattern, value) -> stringResource(OmniaR.string.omnia_login_field_invalid)
    else -> null
}

private fun OmniaLoginInputField.isValid(value: String): Boolean =
    if (value.isBlank()) optional else OmniaLoginCookies.matches(pattern, value)

/** What autofill and password managers should offer for a field, if anything. */
private fun OmniaLoginFieldType.autofillType(): ContentType? = when (this) {
    OmniaLoginFieldType.Username -> ContentType.Username
    OmniaLoginFieldType.Password -> ContentType.Password
    OmniaLoginFieldType.Email -> ContentType.EmailAddress
    OmniaLoginFieldType.PhoneNumber -> ContentType.PhoneNumber
    OmniaLoginFieldType.TwoFactorCode -> ContentType.SmsOtpCode
    else -> null
}

private fun Modifier.autofillAs(type: ContentType?): Modifier = if (type == null) this else semantics { contentType = type }

private fun OmniaLoginInputField.keyboardType() = when (type) {
    OmniaLoginFieldType.PhoneNumber -> KeyboardType.Phone
    OmniaLoginFieldType.Email -> KeyboardType.Email
    OmniaLoginFieldType.TwoFactorCode, OmniaLoginFieldType.CaptchaCode -> KeyboardType.Number
    OmniaLoginFieldType.Password -> KeyboardType.Password
    OmniaLoginFieldType.Url, OmniaLoginFieldType.Domain -> KeyboardType.Uri
    else -> KeyboardType.Text
}

@Composable
private fun OmniaInputStep(content: OmniaLoginContent.Input, eventSink: (OmniaNetworkLoginEvent) -> Unit) {
    val step = content.step
    val values = remember(step.stepId) { mutableStateMapOf<String, String>().apply { step.fields.forEach { put(it.id, it.defaultValue) } } }
    var attempted by remember(step.stepId) { mutableStateOf(false) }
    OmniaLoginPage {
        OmniaInstructions(step.instructions)
        step.fields.forEach { field ->
            val value = values[field.id].orEmpty()
            val error = if (attempted) fieldError(field, value) else null
            if (field.type == OmniaLoginFieldType.Select) {
                Text(text = field.name, style = ElementTheme.typography.fontBodyMdMedium)
                field.options.forEach { option ->
                    ListItem(
                        leadingContent = ListItemContent.RadioButton(selected = value == option),
                        enabled = !content.submitting,
                        onClick = { values[field.id] = option },
                    ) { Text(option) }
                }
                error?.let { Text(it, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textCriticalPrimary) }
            } else {
                var visible by remember { mutableStateOf(false) }
                val isPassword = field.type == OmniaLoginFieldType.Password
                TextField(
                    value = value,
                    onValueChange = { values[field.id] = it },
                    label = field.name,
                    supportingText = error ?: field.description.takeIf { it.isNotBlank() },
                    validity = if (error != null) TextFieldValidity.Invalid else TextFieldValidity.None,
                    enabled = !content.submitting,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = field.keyboardType()),
                    visualTransformation = if (isPassword && !visible) PasswordVisualTransformation() else VisualTransformation.None,
                    trailingIcon = if (isPassword) {
                        { PasswordVisibilityToggle(visible = visible, onToggle = { visible = !visible }) }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .autofillAs(field.type.autofillType()),
                )
            }
        }
        content.error?.let { Text(it, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textCriticalPrimary) }
        Button(
            text = stringResource(OmniaR.string.omnia_login_continue),
            showProgress = content.submitting,
            enabled = !content.submitting,
            onClick = {
                attempted = true
                if (step.fields.all { it.isValid(values[it.id].orEmpty()) }) {
                    eventSink(OmniaNetworkLoginEvent.SubmitInput(values.toMap()))
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun OmniaDisplayStep(network: OmniaNetwork, content: OmniaLoginContent.Display, eventSink: (OmniaNetworkLoginEvent) -> Unit) {
    val step = content.step
    val context = LocalContext.current
    OmniaLoginPage {
        OmniaInstructions(step.instructions)
        when (step.kind) {
            OmniaDisplayKind.Qr -> {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    QrCodeImage(data = step.data, forceMaxBrightness = false, modifier = Modifier.size(280.dp))
                }
                Text(
                    text = stringResource(OmniaR.string.omnia_login_qr_hint, network.displayName),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
            OmniaDisplayKind.Emoji -> Text(
                text = step.data,
                style = TextStyle(fontSize = 40.sp),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            OmniaDisplayKind.Code -> {
                SelectionContainer {
                    Text(
                        text = step.data,
                        style = TextStyle(fontSize = 36.sp, fontFamily = FontFamily.Monospace),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedButton(
                    text = stringResource(OmniaR.string.omnia_login_copy_code),
                    onClick = {
                        context.getSystemService(Context.CLIPBOARD_SERVICE)
                            .let { it as? ClipboardManager }
                            ?.setPrimaryClip(ClipData.newPlainText("code", step.data))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OmniaDisplayKind.Nothing -> Unit
        }
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        if (step.canCancel) {
            OutlinedButton(
                text = stringResource(OmniaR.string.omnia_login_back),
                enabled = !content.cancelling,
                onClick = { eventSink(OmniaNetworkLoginEvent.CancelDisplay) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun OmniaCookiesStep(
    content: OmniaLoginContent.Cookies,
    onCollected: (Map<String, String>?) -> Unit,
    eventSink: (OmniaNetworkLoginEvent) -> Unit,
) {
    val step = content.step
    if (content.viaServer) {
        OmniaLoginBrowserStep(content, eventSink)
        return
    }
    Column(modifier = Modifier.fillMaxSize()) {
        if (!step.hidden) {
            Text(
                text = step.instructions.ifBlank { stringResource(OmniaR.string.omnia_login_cookies_hint) },
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        content.error?.let {
            Text(it, style = ElementTheme.typography.fontBodyMdRegular, color = ElementTheme.colors.textCriticalPrimary, modifier = Modifier.padding(16.dp))
        }
        Box(modifier = Modifier.fillMaxSize()) {
            // A hidden step still loads its page, unseen.
            OmniaCookiesWebView(
                step = step,
                onCollected = onCollected,
                onSubmit = { eventSink(OmniaNetworkLoginEvent.SubmitCookies(it)) },
                modifier = if (step.hidden) Modifier.size(1.dp) else Modifier.fillMaxSize(),
            )
            if (step.hidden || content.submitting) {
                Surface(modifier = Modifier.fillMaxSize()) { OmniaLoginSpinner() }
            }
        }
    }
}

/**
 * A cookies step signed in on in omnia's login browser on the server: its screen, made the size of this view, fills it
 * like a page of the app. The sign-in is noticed on the server; the login then goes on by itself.
 */
@Composable
private fun OmniaLoginBrowserStep(content: OmniaLoginContent.Cookies, eventSink: (OmniaNetworkLoginEvent) -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = stringResource(OmniaR.string.omnia_login_browser_hint),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current.density
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            // Once, at the size the window first has: the keyboard later covers part of it, and the page moves the
            // focused field above it instead of the server's screen changing size.
            LaunchedEffect(Unit) { eventSink(OmniaNetworkLoginEvent.OpenLoginBrowser(width, height, density)) }
            content.viewUrl?.let { OmniaLoginBrowserView(viewUrl = it) }
            if (content.viewUrl == null || content.submitting) {
                Surface(modifier = Modifier.fillMaxSize()) { OmniaLoginSpinner() }
            }
        }
    }
}

@Composable
private fun OmniaCompleteStep(network: OmniaNetwork, content: OmniaLoginContent.Complete, eventSink: (OmniaNetworkLoginEvent) -> Unit) {
    OmniaLoginPage {
        Icon(
            imageVector = CompoundIcons.CheckCircleSolid(),
            contentDescription = null,
            tint = ElementTheme.colors.iconSuccessPrimary,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = stringResource(OmniaR.string.omnia_login_complete, network.displayName),
            style = ElementTheme.typography.fontHeadingMdBold,
        )
        OmniaInstructions(content.instructions.ifBlank { stringResource(OmniaR.string.omnia_login_complete_default, network.displayName) })
        Button(
            text = stringResource(OmniaR.string.omnia_login_done),
            onClick = { eventSink(OmniaNetworkLoginEvent.Done) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun OmniaErrorStep(content: OmniaLoginContent.Error, eventSink: (OmniaNetworkLoginEvent) -> Unit) {
    OmniaLoginPage {
        Icon(
            imageVector = CompoundIcons.ErrorSolid(),
            contentDescription = null,
            tint = ElementTheme.colors.iconCriticalPrimary,
            modifier = Modifier.size(48.dp),
        )
        Text(text = stringResource(OmniaR.string.omnia_login_error_title), style = ElementTheme.typography.fontHeadingMdBold)
        Text(
            text = content.message?.takeIf { !content.unsupported } ?: stringResource(OmniaR.string.omnia_login_unsupported),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
        )
        Button(
            text = stringResource(OmniaR.string.omnia_login_try_again),
            onClick = { eventSink(OmniaNetworkLoginEvent.TryAgain) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (content.unsupported) {
            OutlinedButton(
                text = stringResource(OmniaR.string.omnia_login_use_bot),
                onClick = { eventSink(OmniaNetworkLoginEvent.UseBot) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun OmniaDiscordChoice(eventSink: (OmniaNetworkLoginEvent) -> Unit) {
    OmniaLoginPage {
        Button(
            text = stringResource(OmniaR.string.omnia_login_discord_web),
            onClick = { eventSink(OmniaNetworkLoginEvent.DiscordWeb) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            text = stringResource(OmniaR.string.omnia_login_discord_token),
            onClick = { eventSink(OmniaNetworkLoginEvent.DiscordPaste) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun OmniaDiscordWeb(content: OmniaLoginContent.DiscordWeb, eventSink: (OmniaNetworkLoginEvent) -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = stringResource(OmniaR.string.omnia_login_discord_web_hint),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Box(modifier = Modifier.fillMaxSize()) {
            OmniaDiscordWebView(onToken = { eventSink(OmniaNetworkLoginEvent.DiscordToken(it)) })
            if (content.submitting) {
                Surface(modifier = Modifier.fillMaxSize()) { OmniaLoginSpinner() }
            }
        }
    }
}

@Composable
private fun OmniaDiscordToken(content: OmniaLoginContent.DiscordToken, eventSink: (OmniaNetworkLoginEvent) -> Unit) {
    var token by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    OmniaLoginPage {
        OmniaInstructions(stringResource(OmniaR.string.omnia_login_discord_token_hint))
        TextField(
            value = token,
            onValueChange = { token = it },
            label = stringResource(OmniaR.string.omnia_login_discord_token_label),
            supportingText = content.error,
            validity = if (content.error != null) TextFieldValidity.Invalid else TextFieldValidity.None,
            enabled = !content.submitting,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { PasswordVisibilityToggle(visible = visible, onToggle = { visible = !visible }) },
            modifier = Modifier
                .fillMaxWidth()
                .autofillAs(ContentType.Password),
        )
        Button(
            text = stringResource(OmniaR.string.omnia_login_continue),
            showProgress = content.submitting,
            enabled = !content.submitting && token.isNotBlank(),
            onClick = { eventSink(OmniaNetworkLoginEvent.DiscordToken(token)) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaNetworkLoginBodyPreview(
    @PreviewParameter(OmniaNetworkLoginStateProvider::class) state: OmniaNetworkLoginState,
) = ElementPreview {
    Surface { OmniaNetworkLoginBody(state) }
}
