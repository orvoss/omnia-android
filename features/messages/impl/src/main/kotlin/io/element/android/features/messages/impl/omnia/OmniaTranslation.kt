/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.text.Spanned
import android.text.style.URLSpan
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAttachmentsContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContentWithAttachment
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.libraries.androidutils.text.LinkifyHelper
import io.element.android.libraries.designsystem.components.dialogs.TextFieldDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Checkbox
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaTranslationEngine
import io.element.android.libraries.omnia.OmniaTranslationStatus
import io.element.android.libraries.omnia.OmniaTranslations
import io.element.android.wysiwyg.link.Link
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import timber.log.Timber
import java.util.Locale
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: Telegram-style translation of a whole chat. */
data class OmniaTranslationState(
    /** Whether this chat's messages are shown translated. */
    val isOn: Boolean,
    /** Whether to show the translate bar: the chat is in another language, or translation is on. */
    val showBar: Boolean,
    val chatLanguage: String?,
    val targetLanguage: String,
    val engine: OmniaTranslationEngine?,
    /** Messages of this chat sent for translation so far (the count translated is [translations]' size). */
    val asked: Int = 0,
    val hasGeminiKey: Boolean,
    /** Each translated message's original text to its translation (Telegram buttons' texts too). */
    val translations: ImmutableMap<String, String>,
    /** How many of the messages asked for are translated (buttons left out), for the bar. */
    val translatedCount: Int = translations.size,
    /** Texts still waiting for their translation. */
    val pending: ImmutableSet<String> = persistentSetOf(),
    /** Called with a waiting text when it shows on screen (true) and leaves it (false), so it's translated first. */
    val onShown: (String, Boolean) -> Unit = { _, _ -> },
    /** Whether what you send is translated into the chat's language first. */
    val outgoingOn: Boolean = false,
    /** A model download in progress, or why the last translation failed. */
    val status: OmniaTranslationStatus? = null,
    val eventSink: (OmniaTranslationEvent) -> Unit,
)

sealed interface OmniaTranslationEvent {
    data object Toggle : OmniaTranslationEvent
    data object Dismiss : OmniaTranslationEvent
    data class SetGeminiKey(val key: String) : OmniaTranslationEvent
    data object ToggleOutgoing : OmniaTranslationEvent
}

/** A translated chat's messages for [TimelineItemTextView]: each translated text's translation, and those still to come. */
@Immutable
data class OmniaTimelineTranslation(
    val translations: ImmutableMap<String, String>,
    val pending: ImmutableSet<String>,
    val onShown: (String, Boolean) -> Unit = { _, _ -> },
)

/** Null when the chat isn't translated. */
val LocalOmniaTranslations = compositionLocalOf<OmniaTimelineTranslation?> { null }

/** A message's translation, marked as one (Telegram-style), in place of its text. */
@Composable
fun OmniaTranslatedText(
    translation: String,
    onTextLayout: (TextLayoutResult) -> Unit,
    modifier: Modifier = Modifier,
    links: ImmutableList<Link> = persistentListOf(),
    onLinkClick: (Link) -> Unit = {},
    onLinkLongClick: (Link) -> Unit = {},
) {
    // The original's links stay tappable: inline where the translation still has their URL or label, else listed under it.
    val linkStyles = TextLinkStyles(style = SpanStyle(color = ElementTheme.colors.textLinkExternal, textDecoration = TextDecoration.Underline))
    val currentOnLinkClick by rememberUpdatedState(onLinkClick)
    val (text, leftover) = remember(translation, links, linkStyles) {
        omniaLinkedTranslation(translation, links, linkStyles) { currentOnLinkClick(it) }
    }
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Text(text = text, style = ElementTheme.typography.fontBodyLgRegular, color = ElementTheme.colors.textPrimary)
        leftover.forEach { link ->
            Text(
                text = "🔗 " + link.text.takeIf { it.isNotBlank() && it != link.url }.orEmpty().ifEmpty { link.url },
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textLinkExternal,
                textDecoration = TextDecoration.Underline,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .combinedClickable(onClick = { onLinkClick(link) }, onLongClick = { onLinkLongClick(link) }),
            )
        }
        Text(
            text = "✨ " + stringResource(OmniaR.string.omnia_translate_translated),
            style = ElementTheme.typography.fontBodyXsRegular,
            color = ElementTheme.colors.textSecondary,
            onTextLayout = onTextLayout,
        )
    }
}

/** The links of a message (or caption): its formatted text's, else the URLs in its plain text. */
fun omniaLinksIn(formatted: CharSequence?, plain: String): ImmutableList<Link> {
    val spanned = (formatted as? Spanned) ?: (LinkifyHelper.linkify(plain) as? Spanned) ?: return persistentListOf()
    return spanned.getSpans(0, spanned.length, URLSpan::class.java)
        .sortedBy { spanned.getSpanStart(it) }
        .map { Link(url = it.url, text = spanned.subSequence(spanned.getSpanStart(it), spanned.getSpanEnd(it)).toString()) }
        .distinctBy { it.url }
        .toImmutableList()
}

/**
 * The translation with links: the URLs it contains, and the original's links whose label is still in it.
 * Also returns the original's links it couldn't place (a hidden link whose label was translated).
 */
internal fun omniaLinkedTranslation(
    translation: String,
    links: List<Link>,
    styles: TextLinkStyles,
    onClick: (Link) -> Unit,
): Pair<AnnotatedString, List<Link>> {
    val placed = mutableListOf<Pair<IntRange, Link>>()
    (LinkifyHelper.linkify(translation) as? Spanned)?.let { spanned ->
        spanned.getSpans(0, spanned.length, URLSpan::class.java).forEach { span ->
            val start = spanned.getSpanStart(span)
            val end = spanned.getSpanEnd(span)
            if (start in 0 until end) placed += (start until end) to Link(url = span.url, text = translation.substring(start, end))
        }
    }
    val leftover = mutableListOf<Link>()
    links.forEach { link ->
        if (translation.contains(link.url) || placed.any { it.second.url == link.url }) return@forEach
        val label = link.text.trim()
        var at = if (label.length >= 2) translation.indexOf(label, ignoreCase = true) else -1
        while (at >= 0 && placed.any { (range, _) -> at <= range.last && at + label.length > range.first }) {
            at = translation.indexOf(label, startIndex = at + 1, ignoreCase = true)
        }
        if (at >= 0) placed += (at until at + label.length) to link else leftover += link
    }
    val text = buildAnnotatedString {
        append(translation)
        placed.forEach { (range, link) ->
            addLink(LinkAnnotation.Clickable(tag = link.url, styles = styles) { onClick(link) }, range.first, range.last + 1)
        }
    }
    return text to leftover
}

/** A message waiting for its translation: its text, pulsing, with "Translating…" under it. */
@Composable
fun OmniaTranslatingText(original: String, onTextLayout: (TextLayoutResult) -> Unit, modifier: Modifier = Modifier) {
    // The timeline only composes what's on screen (and a little around it): those messages are translated first.
    val onShown = LocalOmniaTranslations.current?.onShown
    if (onShown != null) {
        DisposableEffect(original, onShown) {
            onShown(original, true)
            onDispose { onShown(original, false) }
        }
    }
    val pulse by rememberInfiniteTransition(label = "omniaTranslating").animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 700), RepeatMode.Reverse),
        label = "omniaTranslatingAlpha",
    )
    Column(modifier = modifier) {
        Text(
            text = original,
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.graphicsLayer { alpha = pulse },
        )
        Text(
            text = "✨ " + stringResource(OmniaR.string.omnia_translate_translating),
            style = ElementTheme.typography.fontBodyXsRegular,
            color = ElementTheme.colors.textActionAccent,
            onTextLayout = onTextLayout,
        )
    }
}

/** The text of a message that translation covers: a text message's, or a file's caption. */
internal fun TimelineItemEventContent.omniaTranslatableText(): String? = when (this) {
    is TimelineItemTextBasedContent -> body
    is TimelineItemEventContentWithAttachment -> caption
    is TimelineItemGalleryContent -> caption
    is TimelineItemAttachmentsContent -> caption
    else -> null
}?.takeIf { it.isNotBlank() }

private const val DETECT_MESSAGES = 30
private const val MIN_MESSAGES_TO_DETECT = 3

// Batch sizes, newest messages first: Telegram (the server's first choice) takes ~2 s for one message and ~6 s for 8,
// so the few on screen go first and show quickly, then the rest go in bigger batches. The last size repeats; it stays
// at 12 because when Telegram can't translate, the server's model (4 at a time, slow) must answer within the app's timeout.
private val TRANSLATE_BATCHES = listOf(3, 8, 12)

// Batches asked for at once: the server's model translates 4 messages at a time, and waiting for one batch before
// sending the next left it idle.
private const val BATCHES_AT_ONCE = 2

@Composable
fun presentOmniaTranslation(
    translator: OmniaTranslations,
    roomId: RoomId,
    items: ImmutableList<TimelineItem>,
    // Telegram buttons' texts under others' messages: translated after the messages when the chat is.
    buttonTexts: List<String> = emptyList(),
): OmniaTranslationState {
    val translatedRooms by translator.translatedRooms.collectAsState()
    // Messages translated one at a time (from their menu), in this chat or not.
    val translatedMessages by translator.translatedMessages.collectAsState()
    val status by translator.status.collectAsState()
    val isOn = roomId.value in translatedRooms
    var hasGeminiKey by remember { mutableStateOf(translator.geminiKey != null) }
    var outgoingLanguage by remember { mutableStateOf(translator.outgoingLanguage(roomId.value)) }
    var chatLanguage by remember { mutableStateOf<String?>(null) }
    var offerDismissed by remember(roomId) { mutableStateOf(translator.isOfferDismissed(roomId.value)) }
    var translations by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // This chat's own progress, for the bar: how many messages were asked for, and what translated the last ones.
    var asked by remember { mutableStateOf(0) }
    // Texts whose translation has been asked for and answered (translated or not).
    var done by remember { mutableStateOf<Set<String>>(emptySet()) }
    var chatEngine by remember { mutableStateOf<OmniaTranslationEngine?>(null) }
    // Waiting texts on screen, with how many times each is shown: they go before the rest.
    val onScreen = remember { mutableStateMapOf<String, Int>() }
    val onShown: (String, Boolean) -> Unit = remember {
        { text, shown ->
            val count = (onScreen[text] ?: 0) + if (shown) 1 else -1
            if (count > 0) onScreen[text] = count else onScreen.remove(text)
        }
    }
    // Other people's text messages, newest first: those are what get translated.
    val texts = remember(items) {
        items.asSequence()
            .filterIsInstance<TimelineItem.Event>()
            .filterNot { it.isMine }
            .mapNotNull { it.content.omniaTranslatableText() }
            .distinct()
            .toList()
    }
    // Every text message here, yours included: any can be translated from its menu.
    val allTexts = remember(items) {
        items.asSequence()
            .filterIsInstance<TimelineItem.Event>()
            .mapNotNull { it.content.omniaTranslatableText() }
            .toSet()
    }
    val singles = remember(allTexts, translatedMessages) { translatedMessages.filter { it in allTexts } }
    // Texts that are only buttons' (not a message's), left out of the bar's counts.
    val buttonOnly = remember(buttonTexts, allTexts) { buttonTexts.filterNot { it in allTexts }.toSet() }
    val latestButtonOnly by rememberUpdatedState(buttonOnly)
    // What to translate: the whole chat's messages from others (then their buttons) when it's on, and the messages
    // picked one by one.
    val wanted = remember(isOn, texts, buttonOnly, singles) { ((if (isOn) texts + buttonOnly else emptyList()) + singles).distinct() }
    val canDetect = texts.size >= MIN_MESSAGES_TO_DETECT
    // Tried again as messages load, until the language is known. Auto-detection waits for 3+ messages so short chats
    // don't false-trigger the offer banner; once the user manually turns "Translate chat" on, detect from any message.
    LaunchedEffect(roomId, texts, isOn) {
        if ((canDetect || (isOn && texts.isNotEmpty())) && chatLanguage == null) {
            chatLanguage = runCatching { translator.detectLanguage(texts.take(DETECT_MESSAGES)) }.getOrNull()
        }
    }
    val target = translator.targetLanguage
    // Retried once a model has downloaded.
    val downloading = status is OmniaTranslationStatus.Downloading
    // Not restarted as messages load (that cancelled the batch being translated): it waits for texts it hasn't tried.
    val latestTexts by rememberUpdatedState(wanted)
    LaunchedEffect(downloading) {
        val tried = mutableSetOf<String>()
        var batches = 0
        done = emptySet()
        val slots = Semaphore(BATCHES_AT_ONCE)
        while (true) {
            slots.acquire()
            // Let the timeline settle while scrolling or loading.
            delay(300)
            val size = TRANSLATE_BATCHES.getOrElse(batches) { TRANSLATE_BATCHES.last() }
            val untried = latestTexts.filterNot { it in translations || it in tried }
            // What's on screen first, then the newest.
            val batch = (untried.filter { it in onScreen } + untried).distinct().take(size)
            if (batch.isEmpty()) {
                slots.release()
                // Caught up: what loads next (new messages, or older ones scrolled to) is on screen, so it starts small.
                batches = 0
                snapshotFlow { latestTexts }.first { current -> current.any { it !in translations && it !in tried } }
                continue
            }
            tried += batch
            batches++
            asked = tried.count { it !in latestButtonOnly }
            launch {
                try {
                    val results = translator.translate(batch)
                    translations = translations + batch.zip(results).mapNotNull { (original, result) -> result?.let { original to it.text } }
                    done = done + batch
                    results.firstNotNullOfOrNull { it?.engine }?.let { chatEngine = it }
                    if (chatLanguage == null) {
                        val detected = results.mapNotNull { it?.sourceLanguage }
                            .firstOrNull { it.substringBefore('-') != target.substringBefore('-') }
                            ?: results.firstNotNullOfOrNull { it?.sourceLanguage }
                        if (detected != null) chatLanguage = detected
                    }
                    Timber.i("Translation: ${results.count { it != null }}/${batch.size} of a batch translated (${chatEngine ?: "nothing back"})")
                } finally {
                    slots.release()
                }
            }
        }
    }
    // Like Telegram: a chat whose messages are in another language offers to translate them, until the offer is closed.
    val offer = chatLanguage?.let { it.substringBefore('-') != target.substringBefore('-') } == true && !offerDismissed
    return OmniaTranslationState(
        isOn = isOn,
        showBar = isOn || outgoingLanguage != null || offer,
        chatLanguage = chatLanguage,
        targetLanguage = target,
        engine = chatEngine,
        asked = asked,
        hasGeminiKey = hasGeminiKey,
        translations = translations.filterKeys { isOn || it in singles }.toImmutableMap(),
        translatedCount = translations.keys.count { (isOn || it in singles) && it !in buttonOnly },
        pending = wanted.filterNot { it in translations || it in done }.toImmutableSet(),
        onShown = onShown,
        outgoingOn = outgoingLanguage != null,
        status = if (isOn) status else null,
        eventSink = { event ->
            when (event) {
                OmniaTranslationEvent.Toggle -> translator.setRoomTranslated(roomId.value, !isOn)
                OmniaTranslationEvent.Dismiss -> {
                    translator.dismissOffer(roomId.value)
                    offerDismissed = true
                    translator.setRoomTranslated(roomId.value, false)
                    translator.setOutgoingLanguage(roomId.value, null)
                    outgoingLanguage = null
                }
                OmniaTranslationEvent.ToggleOutgoing -> {
                    outgoingLanguage = if (outgoingLanguage != null) null else chatLanguage
                    translator.setOutgoingLanguage(roomId.value, outgoingLanguage)
                }
                is OmniaTranslationEvent.SetGeminiKey -> {
                    translator.geminiKey = event.key.ifBlank { null }
                    hasGeminiKey = translator.geminiKey != null
                }
            }
        },
    )
}

private fun languageName(code: String?): String? = code?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).ifBlank { null } }

/** The bar at the top of a chat: "Translate to English", or "Translated from Spanish · Show original". */
@Composable
fun OmniaTranslateBar(state: OmniaTranslationState, modifier: Modifier = Modifier) {
    if (!state.showBar) return
    var showKeyDialog by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    // Always a card floating over the top of the chat, like Telegram's.
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .shadow(6.dp, shape)
            .clip(shape)
            .background(ElementTheme.colors.bgSubtleSecondary)
            .clickable { state.eventSink(OmniaTranslationEvent.Toggle) }
            .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = CompoundIcons.Translate(),
            contentDescription = null,
            tint = ElementTheme.colors.iconAccentPrimary,
            modifier = Modifier.size(20.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            val target = languageName(state.targetLanguage) ?: state.targetLanguage
            Text(
                text = if (state.isOn) {
                    stringResource(OmniaR.string.omnia_translate_show_original)
                } else {
                    stringResource(OmniaR.string.omnia_translate_to, target)
                },
                style = ElementTheme.typography.fontBodyMdMedium,
                color = ElementTheme.colors.textActionAccent,
            )
            val from = languageName(state.chatLanguage)
            val status = state.status
            val detail = when {
                status is OmniaTranslationStatus.Downloading ->
                    stringResource(OmniaR.string.omnia_translate_downloading, languageName(status.language) ?: status.language)
                status is OmniaTranslationStatus.Failed -> stringResource(OmniaR.string.omnia_translate_failed, status.reason)
                state.isOn && state.asked > 0 && state.translatedCount == 0 ->
                    stringResource(OmniaR.string.omnia_translate_none_back, state.asked)
                state.isOn && state.asked > 0 -> stringResource(
                    OmniaR.string.omnia_translate_progress,
                    state.translatedCount,
                    state.asked,
                    stringResource(
                        when (state.engine) {
                            OmniaTranslationEngine.Gemini -> OmniaR.string.omnia_translate_by_gemini
                            OmniaTranslationEngine.OnPhone -> OmniaR.string.omnia_translate_on_phone
                            else -> OmniaR.string.omnia_translate_by_telegram
                        }
                    ),
                )
                from != null -> stringResource(OmniaR.string.omnia_translate_chat_in, from)
                else -> null
            }
            if (detail != null) {
                Text(
                    text = detail,
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // Settings: translating what you send into the chat's language, and the Gemini key.
        Box {
            IconButton(onClick = { showMenu = true }) {
                Icon(imageVector = CompoundIcons.Settings(), contentDescription = stringResource(OmniaR.string.omnia_translate_settings_title))
            }
            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                val chatLanguageName = languageName(state.chatLanguage)
                if (chatLanguageName != null || state.outgoingOn) {
                    DropdownMenuItem(
                        text = { Text(stringResource(OmniaR.string.omnia_translate_outgoing, chatLanguageName ?: state.chatLanguage.orEmpty())) },
                        leadingIcon = { Checkbox(checked = state.outgoingOn, onCheckedChange = null) },
                        onClick = {
                            showMenu = false
                            state.eventSink(OmniaTranslationEvent.ToggleOutgoing)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(OmniaR.string.omnia_translate_gemini_key)) },
                    leadingIcon = { Icon(imageVector = CompoundIcons.Key(), contentDescription = null) },
                    onClick = {
                        showMenu = false
                        showKeyDialog = true
                    },
                )
            }
        }
        IconButton(onClick = { state.eventSink(OmniaTranslationEvent.Dismiss) }) {
            Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(OmniaR.string.omnia_translate_hide))
        }
    }
    if (showKeyDialog) {
        TextFieldDialog(
            title = stringResource(OmniaR.string.omnia_translate_gemini_key),
            value = null,
            placeholder = stringResource(OmniaR.string.omnia_translate_gemini_key_placeholder),
            supportingText = stringResource(
                if (state.hasGeminiKey) OmniaR.string.omnia_translate_gemini_key_set else OmniaR.string.omnia_translate_gemini_key_hint
            ),
            onSubmit = {
                state.eventSink(OmniaTranslationEvent.SetGeminiKey(it))
                showKeyDialog = false
            },
            onDismissRequest = { showKeyDialog = false },
        )
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaTranslateBarPreview() = ElementPreview {
    OmniaTranslateBar(
        OmniaTranslationState(
            isOn = false,
            showBar = true,
            chatLanguage = "es",
            targetLanguage = "en",
            engine = null,
            hasGeminiKey = false,
            translations = persistentMapOf(),
            eventSink = {},
        )
    )
}
