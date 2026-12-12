/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.OmniaReactionAnimation
import io.element.android.libraries.omnia.OmniaReactionAnimationSettings
import kotlinx.coroutines.delay
import timber.log.Timber
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * Omnia: a little animation over a message when it gets a reaction, a different one per emoji, like Google Messages'
 * (hearts float up from a ❤️, 😂 rocks with flying tears, 😮 sparks, 😢 drips, 😠 shakes, 👍 punches up, 🔥 flickers,
 * 🎉 throws confetti, anything else pops). Played once per reaction, while the message is on screen, for reactions
 * under [OMNIA_BURST_WINDOW_MILLIS] old (so a chat opened just after a reaction plays it too).
 *
 * `TimelineItemRow` makes it ([rememberOmniaReactionBurst]) and provides it through [LocalOmniaReactionBurst];
 * `TimelineItemEventRow` moves the bubble ([omniaReactionBurstBubble]) and draws [OmniaReactionBurstOverlay] over it.
 */
enum class OmniaBurstStyle { Love, Laugh, Wow, Sad, Angry, Approve, Fire, Party, Pop }

internal const val OMNIA_BURST_WINDOW_MILLIS = 2 * 60_000L

private val LOVE = setOf(
    "❤",
    "🧡",
    "💛",
    "💚",
    "💙",
    "💜",
    "🖤",
    "🤍",
    "🤎",
    "🩷",
    "🩵",
    "🩶",
    "💕",
    "💖",
    "💗",
    "💓",
    "💞",
    "💘",
    "💝",
    "❣",
    "😍",
    "🥰",
    "😘",
    "😻",
    "❤‍🔥",
    "🫶",
)
private val LAUGH = setOf("😂", "🤣", "😆", "😹", "😅", "😁", "😄", "😃", "😀", "😝", "😜")
private val WOW = setOf("😮", "😯", "😲", "😱", "🤯", "😳", "🙀", "👀", "😦", "😧")
private val SAD = setOf("😢", "😭", "🥺", "😞", "😔", "😿", "💔", "☹", "🙁", "😥", "😪", "🥲")
private val ANGRY = setOf("😠", "😡", "🤬", "👿", "💢", "😤", "👎")
private val APPROVE = setOf("👍", "👏", "🙌", "💯", "✅", "✔", "👌", "🤝", "💪", "🙏", "🫡", "🤙")
private val FIRE = setOf("🔥", "💥", "⚡", "🚀", "☄")
private val PARTY = setOf("🎉", "🥳", "🎊", "🎈", "✨", "🎂", "🍾", "🏆", "🥂", "🎆", "🎇")

/** The animation for a reaction [key]: skin tones and emoji presentation selectors don't change it. */
fun omniaBurstStyleOf(key: String): OmniaBurstStyle {
    val bare = buildString {
        var i = 0
        while (i < key.length) {
            val cp = key.codePointAt(i)
            if (cp != 0xFE0F && cp !in 0x1F3FB..0x1F3FF) appendCodePoint(cp)
            i += Character.charCount(cp)
        }
    }
    return when (bare) {
        in LOVE -> OmniaBurstStyle.Love
        in LAUGH -> OmniaBurstStyle.Laugh
        in WOW -> OmniaBurstStyle.Wow
        in SAD -> OmniaBurstStyle.Sad
        in ANGRY -> OmniaBurstStyle.Angry
        in APPROVE -> OmniaBurstStyle.Approve
        in FIRE -> OmniaBurstStyle.Fire
        in PARTY -> OmniaBurstStyle.Party
        else -> OmniaBurstStyle.Pop
    }
}

/** The newest reaction on a message: who sent which emoji, and when. */
internal data class OmniaNewestReaction(val key: String, val senderId: String, val timestamp: Long)

internal fun TimelineItem.Event.omniaNewestReaction(): OmniaNewestReaction? =
    reactionsState.reactions
        .flatMap { reaction -> reaction.senders.map { OmniaNewestReaction(reaction.key, it.senderId.value, it.timestamp) } }
        .maxByOrNull { it.timestamp }

/** The reactions already played in this process, so scrolling a message back into view doesn't play it again. */
internal object OmniaPlayedReactionBursts {
    private const val MAX = 500
    private val played = LinkedHashSet<String>()

    /** True the first time it's called for this reaction. */
    @Synchronized
    fun claim(eventId: String, reaction: OmniaNewestReaction): Boolean {
        if (!played.add(idOf(eventId, reaction))) return false
        if (played.size > MAX) played.remove(played.first())
        return true
    }

    /** Lets a reaction whose animation was stopped before it finished play again. */
    @Synchronized
    fun release(eventId: String, reaction: OmniaNewestReaction) {
        played.remove(idOf(eventId, reaction))
    }

    private fun idOf(eventId: String, reaction: OmniaNewestReaction) = "$eventId|${reaction.key}|${reaction.senderId}"
}

internal class OmniaBurstParticle(
    /** Direction it flies, in radians (0 is right, -π/2 up). */
    val angle: Float,
    /** How far it goes, 0.6 to 1. */
    val reach: Float,
    /** When it starts, as a fraction of the animation. */
    val delay: Float,
    /** A random number for size, sway and spin, -1 to 1. */
    val wobble: Float,
    val color: Color,
)

@Stable
class OmniaReactionBurst internal constructor(
    val emoji: String,
    val style: OmniaBurstStyle,
    seed: Int,
    /** Google's animation for the emoji (Google style, see [OmniaGoogleReactionOverlay]), or null for the Classic one. */
    val googleAsset: String? = null,
) {
    internal val progressAnimatable = Animatable(0f)

    /** From 0 to 1 over the animation. Read it while drawing or in a graphics layer. */
    val t: Float get() = progressAnimatable.value

    internal val durationMillis: Int = if (googleAsset != null) {
        OMNIA_GOOGLE_BURST_DURATION_MILLIS
    } else {
        when (style) {
        OmniaBurstStyle.Love, OmniaBurstStyle.Party -> 1900
        OmniaBurstStyle.Sad -> 1800
        else -> 1600
    }
    }

    /** The small emojis around the big one ([particleGlyph]), or the shapes drawn behind it. */
    internal val particles: List<OmniaBurstParticle> = Random(seed).let { random ->
        val count = when (style) {
            OmniaBurstStyle.Love -> 7
            OmniaBurstStyle.Laugh -> 6
            OmniaBurstStyle.Wow -> 12
            OmniaBurstStyle.Sad -> 4
            OmniaBurstStyle.Angry -> 3
            OmniaBurstStyle.Approve -> 10
            OmniaBurstStyle.Fire -> 14
            OmniaBurstStyle.Party -> 26
            OmniaBurstStyle.Pop -> 6
        }
        List(count) { i ->
            val spread = 2 * PI.toFloat() * i / count
            OmniaBurstParticle(
                angle = when (style) {
                    // Rising, a little to either side.
                    OmniaBurstStyle.Love, OmniaBurstStyle.Fire -> -PI.toFloat() / 2 + random.between(-0.6f, 0.6f)
                    // Thrown off both sides, upwards.
                    OmniaBurstStyle.Laugh -> if (i % 2 == 0) random.between(-2.7f, -2.1f) else random.between(-1.0f, -0.4f)
                    // Mostly upwards, every direction.
                    OmniaBurstStyle.Party -> -PI.toFloat() / 2 + random.between(-1.4f, 1.4f)
                    // Around the emoji, evenly.
                    else -> spread + random.between(-0.15f, 0.15f)
                },
                reach = random.between(0.6f, 1f),
                delay = when (style) {
                    OmniaBurstStyle.Love -> 0.12f + i * 0.06f
                    OmniaBurstStyle.Laugh -> 0.2f + (i / 2) * 0.12f
                    OmniaBurstStyle.Sad -> 0.3f + i * 0.13f
                    OmniaBurstStyle.Angry -> 0.2f + i * 0.14f
                    OmniaBurstStyle.Fire -> random.between(0.05f, 0.55f)
                    OmniaBurstStyle.Party -> random.between(0.08f, 0.16f)
                    else -> 0.14f
                },
                wobble = random.between(-1f, 1f),
                color = when (style) {
                    OmniaBurstStyle.Party -> CONFETTI[i % CONFETTI.size]
                    OmniaBurstStyle.Fire -> if (i % 3 == 0) Color(0xFFFFD54F) else Color(0xFFFF7A1A)
                    OmniaBurstStyle.Wow -> if (i % 2 == 0) Color(0xFFFFC83D) else Color(0xFFFFE9A6)
                    else -> Color.Unspecified
                },
            )
        }
    }

    /** The emoji the particles are drawn as, or null when they're shapes. */
    internal val particleGlyph: String? = when (style) {
        OmniaBurstStyle.Love -> if (emoji.startsWith("😍") || emoji.startsWith("🥰") || emoji.startsWith("😘") ||
            emoji.startsWith("😻") || emoji.startsWith("🫶")) {
                "❤️"
            } else {
                emoji
            }
        OmniaBurstStyle.Laugh, OmniaBurstStyle.Sad -> "💧"
        OmniaBurstStyle.Angry -> "💢"
        OmniaBurstStyle.Fire -> if (emoji.startsWith("🔥")) "🔥" else null
        OmniaBurstStyle.Pop -> emoji
        else -> null
    }
}

/** The reaction animation playing on the message being drawn, or null. */
val LocalOmniaReactionBurst = staticCompositionLocalOf<OmniaReactionBurst?> { null }

/**
 * The animation for [event]'s newest reaction while it plays, else null. [isPlaced] is whether the row has been laid out
 * on screen (a prefetched row is composed before it shows); [enabled] is false where it shouldn't play (pinned list,
 * selection mode).
 */
@Composable
fun rememberOmniaReactionBurst(event: TimelineItem.Event?, isPlaced: Boolean, enabled: Boolean): OmniaReactionBurst? {
    if (event == null || LocalInspectionMode.current) return null
    val context = LocalContext.current
    val newest = remember(event.reactionsState) { event.omniaNewestReaction() }
    // Keyed by the reaction (emoji and sender), not its timestamp: your own reaction's local echo is replaced by the
    // server's copy, with another timestamp, while its animation plays, which used to stop it for good.
    val latestNewest by rememberUpdatedState(newest)
    var burst by remember { mutableStateOf<OmniaReactionBurst?>(null) }
    val eventId = event.eventId?.value ?: return null
    LaunchedEffect(newest?.key, newest?.senderId, isPlaced, enabled) {
        val newest = latestNewest
        if (newest == null || !isPlaced || !enabled || event.omniaDeleted) return@LaunchedEffect
        if (System.currentTimeMillis() - newest.timestamp > OMNIA_BURST_WINDOW_MILLIS) return@LaunchedEffect
        if (!OmniaPlayedReactionBursts.claim(eventId, newest)) return@LaunchedEffect
        Timber.i("Omnia: reaction animation on $eventId")
        var finished = false
        val googleAsset = if (OmniaReactionAnimationSettings.style.value == OmniaReactionAnimation.Google) {
            omniaGoogleAnimationAsset(newest.key, OmniaGoogleAnimations.available(context))
        } else {
            null
        }
        val next = OmniaReactionBurst(
            emoji = newest.key,
            style = omniaBurstStyleOf(newest.key),
            seed = (eventId + newest.key).hashCode(),
            googleAsset = googleAsset,
        )
        try {
            // Lets the reaction's chip and a just-opened chat settle first.
            delay(200)
            burst = next
            next.progressAnimatable.animateTo(1f, tween(durationMillis = next.durationMillis, easing = LinearEasing))
            finished = true
        } finally {
            if (burst === next) burst = null
            if (!finished) OmniaPlayedReactionBursts.release(eventId, newest)
        }
    }
    return burst
}

/** Moves the message's bubble along with the animation: a heartbeat, a giggle, a jump, a sag, a shake... */
fun Modifier.omniaReactionBurstBubble(burst: OmniaReactionBurst?): Modifier {
    if (burst == null) return this
    return graphicsLayer {
        val t = burst.t
        when (burst.style) {
            OmniaBurstStyle.Love -> scale(1f + 0.04f * (pulse(t, 0.3f, 0.07f) + pulse(t, 0.47f, 0.07f)))
            OmniaBurstStyle.Laugh -> rotationZ = 1.6f * sin(t * PI.toFloat() * 10) * hump(t, 0.15f, 0.75f)
            OmniaBurstStyle.Wow -> scale(1f + 0.07f * pulse(t, 0.2f, 0.1f))
            OmniaBurstStyle.Sad -> translationY = 4.dp.toPx() * hump(t, 0.3f, 0.9f)
            OmniaBurstStyle.Angry -> translationX = 4.dp.toPx() * sin(t * PI.toFloat() * 18) * hump(t, 0.15f, 0.65f)
            OmniaBurstStyle.Approve -> translationY = -7.dp.toPx() * pulse(t, 0.22f, 0.12f)
            OmniaBurstStyle.Fire -> translationY = -1.5f.dp.toPx() * sin(t * PI.toFloat() * 22) * hump(t, 0.1f, 0.7f)
            OmniaBurstStyle.Party -> scale(1f + 0.05f * pulse(t, 0.14f, 0.1f))
            OmniaBurstStyle.Pop -> scale(1f + 0.04f * pulse(t, 0.18f, 0.1f))
        }
    }
}

/** The big emoji and its particles, centred on the bubble and free to spill past it. Decorative only. */
@Composable
fun OmniaReactionBurstOverlay(burst: OmniaReactionBurst, modifier: Modifier = Modifier) {
    burst.googleAsset?.let { asset ->
        Box(modifier, contentAlignment = Alignment.Center) { OmniaGoogleReactionOverlay(asset, burst) }
        return
    }
    val accent = ElementTheme.colors.iconAccentPrimary
    Box(modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) { drawBurstShapes(burst, accent) }
        val glyph = burst.particleGlyph
        if (glyph != null) {
            val glyphSize = if (burst.style == OmniaBurstStyle.Pop || burst.style == OmniaBurstStyle.Love) 20.sp else 16.sp
            burst.particles.forEach { particle ->
                Text(
                    text = glyph,
                    style = TextStyle(fontSize = glyphSize, lineHeight = glyphSize),
                    modifier = Modifier
                        .wrapContentSize(unbounded = true)
                        .graphicsLayer { glyphParticle(burst, particle) },
                )
            }
        }
        Text(
            text = burst.emoji,
            style = TextStyle(fontSize = 46.sp, lineHeight = 50.sp),
            modifier = Modifier
                .wrapContentSize(unbounded = true)
                .graphicsLayer { hero(burst) },
        )
    }
}

private val CONFETTI = listOf(
    Color(0xFFFF4D6D),
    Color(0xFFFFC83D),
    Color(0xFF3DD68C),
    Color(0xFF4DA3FF),
    Color(0xFFB57BFF),
    Color(0xFFFF8A3D),
)

/** The big emoji: pops in, does its move, then floats up and fades. */
private fun GraphicsLayerScope.hero(burst: OmniaReactionBurst) {
    val t = burst.t
    val inT = seg(t, 0f, 0.22f)
    val outT = seg(t, 0.8f, 1f)
    var s = easeOutBack(inT, if (burst.style == OmniaBurstStyle.Wow) 3.2f else 2f)
    var x = 0f
    var y = -outT * 26.dp.toPx()
    var r = 0f
    val live = 1f - outT
    when (burst.style) {
        OmniaBurstStyle.Love -> s *= 1f + 0.22f * (pulse(t, 0.32f, 0.07f) + pulse(t, 0.5f, 0.07f))
        OmniaBurstStyle.Laugh -> {
            val on = seg(t, 0.15f, 0.25f) * live
            r = 18f * sin(t * PI.toFloat() * 10) * on
            y -= abs(sin(t * PI.toFloat() * 5)) * 10.dp.toPx() * on
        }
        OmniaBurstStyle.Wow -> s *= 1f + 0.12f * pulse(t, 0.24f, 0.1f)
        OmniaBurstStyle.Sad -> {
            val sag = easeInOut(seg(t, 0.25f, 0.6f))
            y += sag * 10.dp.toPx()
            r = -10f * sag
            s *= 1f - 0.06f * sag
        }
        OmniaBurstStyle.Angry -> {
            x = 7.dp.toPx() * sin(t * PI.toFloat() * 20) * seg(t, 0.15f, 0.2f) * (1f - seg(t, 0.68f, 0.76f))
            s *= 1f + 0.12f * pulse(t, 0.42f, 0.18f)
        }
        OmniaBurstStyle.Approve -> {
            val punch = 1f - easeOutBack(seg(t, 0f, 0.3f), 2.4f)
            r = -28f * punch
            y += punch * 22.dp.toPx()
            s *= 1f + 0.18f * pulse(t, 0.42f, 0.07f) + 0.12f * pulse(t, 0.56f, 0.06f)
        }
        OmniaBurstStyle.Fire -> s *= 1f + 0.07f * sin(t * PI.toFloat() * 20) * live
        OmniaBurstStyle.Party -> r = 14f * sin(t * PI.toFloat() * 4) * seg(t, 0.15f, 0.3f) * live
        OmniaBurstStyle.Pop -> Unit
    }
    scale(s)
    translationX = x
    translationY = y
    rotationZ = r
    alpha = 1f - outT
}

/** One small emoji: hearts rising, tears thrown or falling, anger marks popping, copies bursting out. */
private fun GraphicsLayerScope.glyphParticle(burst: OmniaReactionBurst, p: OmniaBurstParticle) {
    val t = burst.t
    when (burst.style) {
        OmniaBurstStyle.Love, OmniaBurstStyle.Fire -> {
            val life = seg(t, p.delay, p.delay + if (burst.style == OmniaBurstStyle.Fire) 0.4f else 0.55f)
            val rise = (if (burst.style == OmniaBurstStyle.Fire) 70 else 110) * p.reach
            translationX = (cos(p.angle) * 30 * life + sin(life * PI.toFloat() * 2 + p.wobble * 3) * 8).dp.toPx()
            translationY = (-14 - rise * easeOut(life)).dp.toPx()
            scale((0.5f + 0.35f * easeOutBack(seg(life, 0f, 0.3f), 2f)) * (1f - 0.3f * life) * (1f + 0.15f * p.wobble))
            alpha = if (life <= 0f) 0f else 1f - life * life
            rotationZ = 18f * p.wobble * life
        }
        OmniaBurstStyle.Laugh -> {
            val life = seg(t, p.delay, p.delay + 0.42f)
            val v = 95f * p.reach
            translationX = (cos(p.angle) * v * life).dp.toPx()
            translationY = (-6 + sin(p.angle) * v * life + 120 * life * life).dp.toPx()
            rotationZ = Math.toDegrees(p.angle.toDouble()).toFloat() + 90f
            scale(0.7f)
            alpha = if (life <= 0f) 0f else 1f - seg(life, 0.6f, 1f)
        }
        OmniaBurstStyle.Sad -> {
            val life = seg(t, p.delay, p.delay + 0.4f)
            translationX = ((if (p.angle.mod(2 * PI.toFloat()) < PI) 10 else -10) + p.wobble * 3).dp.toPx()
            translationY = (12 + 85 * life * life * p.reach).dp.toPx()
            scale(0.55f + 0.2f * seg(life, 0f, 0.3f))
            alpha = if (life <= 0f) 0f else 1f - seg(life, 0.7f, 1f)
        }
        OmniaBurstStyle.Angry -> {
            val life = seg(t, p.delay, p.delay + 0.3f)
            val a = -PI.toFloat() / 2 + (p.angle.mod(2 * PI.toFloat()) - PI.toFloat()) * 0.5f
            translationX = (cos(a) * 34).dp.toPx()
            translationY = (sin(a) * 34).dp.toPx()
            scale(easeOutBack(seg(life, 0f, 0.4f), 3f) * (1f - seg(life, 0.7f, 1f)))
            alpha = if (life <= 0f || life >= 1f) 0f else 1f
        }
        else -> {
            val life = seg(t, p.delay, p.delay + 0.5f)
            val d = 52f * p.reach * easeOut(life)
            translationX = (cos(p.angle) * d).dp.toPx()
            translationY = (sin(p.angle) * d).dp.toPx()
            scale(0.55f * (1f - 0.4f * life))
            alpha = if (life <= 0f) 0f else 1f - seg(life, 0.5f, 1f)
        }
    }
}

/** Sparks, a ring, confetti and embers, behind the big emoji. */
private fun DrawScope.drawBurstShapes(burst: OmniaReactionBurst, accent: Color) {
    val t = burst.t
    val c = center
    when (burst.style) {
        OmniaBurstStyle.Wow -> {
            val life = seg(t, 0.14f, 0.5f)
            if (life in 0.001f..0.999f) {
                drawCircle(
                    accent.copy(alpha = 0.5f * (1f - life)),
                    radius = (24 + 46 * easeOut(life)).dp.toPx(),
                    center = c,
                    style = Stroke(width = (3 * (1f - life)).dp.toPx() + 0.5f)
                )
                burst.particles.forEach { p ->
                    val inner = (26 + 30 * easeOut(life) * p.reach).dp.toPx()
                    val length = (14 * (1f - life)).dp.toPx()
                    val dir = Offset(cos(p.angle), sin(p.angle))
                    drawLine(p.color.copy(alpha = 1f - life), c + dir * inner, c + dir * (inner + length), 3.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        OmniaBurstStyle.Approve -> {
            val life = seg(t, 0.36f, 0.75f)
            if (life in 0.001f..0.999f) {
                burst.particles.forEach { p ->
                    val d = (30 + 34 * easeOut(life) * p.reach).dp.toPx()
                    drawCircle(
                        accent.copy(alpha = 1f - life),
                        radius = (3.5f * (1f - 0.5f * life)).dp.toPx(),
                        center = c + Offset(cos(p.angle), sin(p.angle)) * d
                    )
                }
            }
        }
        OmniaBurstStyle.Angry -> {
            val glow = pulse(t, 0.42f, 0.25f)
            if (glow > 0f) drawCircle(Color(0xFFFF3B30).copy(alpha = 0.28f * glow), radius = 38.dp.toPx(), center = c)
        }
        OmniaBurstStyle.Fire -> burst.particles.forEach { p ->
            val life = seg(t, p.delay, p.delay + 0.35f)
            if (life in 0.001f..0.999f) {
                val x = (cos(p.angle) * 26 * life + p.wobble * 10).dp.toPx()
                val y = (-10 - 90 * p.reach * life).dp.toPx()
                drawCircle(p.color.copy(alpha = 1f - life), radius = (2.5f + p.wobble).dp.toPx(), center = c + Offset(x, y))
            }
        }
        OmniaBurstStyle.Party -> burst.particles.forEach { p ->
            val life = seg(t, p.delay, p.delay + 0.75f)
            if (life in 0.001f..0.999f) {
                val v = 150f * p.reach
                val x = (cos(p.angle) * v * life).dp.toPx()
                val y = (sin(p.angle) * v * life + 140 * life * life).dp.toPx()
                val at = c + Offset(x, y)
                rotate(degrees = 360f * 2 * life * p.wobble + p.angle * 57f, pivot = at) {
                    val w = (if (p.wobble > 0) 8 else 5).dp.toPx()
                    val h = 4.dp.toPx() * (0.4f + 0.6f * abs(cos(life * 12 + p.wobble * 3)))
                    drawRect(p.color.copy(alpha = 1f - seg(life, 0.75f, 1f)), topLeft = at - Offset(w / 2, h / 2), size = Size(w, h))
                }
            }
        }
        else -> Unit
    }
}

private fun GraphicsLayerScope.scale(s: Float) {
    scaleX = s
    scaleY = s
}

/** Where [t] is between [from] and [to], 0 to 1. */
private fun seg(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

/** 1 at [at], falling to 0 [width] either side. */
private fun pulse(t: Float, at: Float, width: Float): Float = max(0f, 1f - abs(t - at) / width).let { it * it }

/** Rises from 0 at [from] to 1 halfway and back to 0 at [to]. */
private fun hump(t: Float, from: Float, to: Float): Float = sin(PI.toFloat() * seg(t, from, to))

private fun easeOut(x: Float): Float = 1f - (1f - x) * (1f - x)

private fun easeInOut(x: Float): Float = if (x < 0.5f) 2 * x * x else 1 - (-2 * x + 2) * (-2 * x + 2) / 2

private fun easeOutBack(x: Float, overshoot: Float): Float {
    val c3 = overshoot + 1
    val u = x - 1
    return 1 + c3 * u * u * u + overshoot * u * u
}

private fun Random.between(from: Float, until: Float): Float = from + nextFloat() * (until - from)
