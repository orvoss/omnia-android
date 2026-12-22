/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast

/**
 * Omnia: finds the one-time code in a verification message ("Your Google verification code is 123456", Telegram's
 * "Login code: 12345"), so such chats can go to the Codes list instead of the inbox and their notifications can offer
 * "Copy code". A message counts when it says it's a code (one of [KEYWORDS]) and has a 4-8 digit number (or two groups
 * of 3 or 4, "123 456", "123-456"); promotions ("promo code", "% off") and postcodes don't.
 */
object OmniaVerificationCodes {
    /** The code in [text] (digits only, "123456" for "123-456" or "G-123456"), or null when it isn't a verification message. */
    fun codeIn(text: CharSequence?): String? {
        if (text == null || text.length > MAX_LENGTH) return null
        val string = text.toString()
        // Most messages have no 4-digit run: skip the rest for them, as the chat list asks for every chat.
        if (!DIGIT_RUN.containsMatchIn(string)) return null
        val keyword = KEYWORD.find(string) ?: return null
        if (NOT_A_CODE.containsMatchIn(string)) return null
        val candidates = CANDIDATE.findAll(string).toList()
        if (candidates.isEmpty()) return null
        // The number after the keyword ("code: 1234"), else the nearest one before it ("1234 is your code").
        val chosen = candidates.firstOrNull { it.range.first >= keyword.range.last } ?: candidates.last()
        return chosen.value.filter(Char::isDigit)
    }

    /**
     * Whether [text], a verification message ([codeIn]) in the one-to-one chat named [chatName], comes from a business or
     * a service and not from a person: the sender is a short code ("22395"), the message names the sender ("Your Uber code"
     * from Uber), or it's worded like a one-time code. A best guess: a person's "the door code is 4821" isn't one.
     */
    fun isAutomated(chatName: String?, text: CharSequence): Boolean {
        val name = chatName?.trim().orEmpty()
        if (SHORT_CODE.matches(name)) return true
        if (PERSONAL.containsMatchIn(text)) return false
        return name.any(Char::isLetter) && text.contains("your $name ", ignoreCase = true) || ONE_TIME_CODE.containsMatchIn(text)
    }

    /**
     * Copies [code] to the clipboard, marked sensitive so the keyboard's and the system's previews don't show it.
     * Android 13 and up confirm a copy themselves; older versions get a toast.
     */
    fun copy(context: Context, code: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(context.getString(R.string.omnia_verification_code), code)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
        }
        clipboard.setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, context.getString(R.string.omnia_code_copied, code), Toast.LENGTH_SHORT).show()
    }

    private const val MAX_LENGTH = 600

    private val SHORT_CODE = Regex("""\d{3,6}""")

    // Someone writing about a code themselves.
    private val PERSONAL = Regex(
        """\bmy\s+(?:\w+\s+){0,3}(?:code|pin|otp|password|passcode)\b|\b(?:can|could) you (?:send|give|tell)\b|\bdid you get\b|\bsend me\b""",
        RegexOption.IGNORE_CASE,
    )

    // Wording people don't use for a door's or a parcel locker's code. omnia-windows has the same patterns.
    private val ONE_TIME_CODE = Regex(
        """\b(?:verification|account security|log[- ]?in|sign[- ]?in|authentication|one[- ]?time|single[- ]use|2fa|two[- ]factor)""" +
            """\s+(?:code|pin|password|passcode)\b|\botp\b|""" +
            """\b(?:not|don['’]?t|never)\s+(?:share|give|disclose|forward)\b|\b(?:expires?|valid)\s+(?:in|for|until)\b|""" +
            """\bto verify (?:your|this|it)\b|\bverify your\b|\bG-\d{4,8}\b|\d\s+is your\b|""" +
            """c[oó]digo de (?:verificaci|seguridad|acceso)|код подтверждения|验证码|認証|인증""",
        RegexOption.IGNORE_CASE,
    )

    private val DIGIT_RUN = Regex("""\d{3}""")

    private val KEYWORD = Regex(
        // Whole words (Java's \b doesn't know non-Latin letters, so the letter checks are spelled out).
        """(?<![\p{L}\p{N}])(codes?|otp|passcode|one[- ]?time|verif\p{L}*|2fa|two[- ]factor|pin|authenticat\p{L}*|""" +
            """c[oó]digo|kode|kod|код\p{L}*|mã)(?![\p{L}\p{N}])|验证码|認証|인증""",
        RegexOption.IGNORE_CASE,
    )

    private val NOT_A_CODE = Regex(
        """\b(promo|promotion|discount|coupon|voucher|post ?code|zip ?code|area code|postal)\b|\d\s?%\s?off\b""",
        RegexOption.IGNORE_CASE,
    )

    // A number on its own: not part of a longer number, a phone number, an amount, a time, a date or a link's path.
    private val CANDIDATE = Regex("""(?<![\w$€£¥+#/.,:-])(?<!\d[- ])(?:[A-Z]-)?(\d{3,4}[- ]\d{3,4}|\d{4,8})(?![\w%/@]|[.,:-]\d|[- ]\d)""")
}
