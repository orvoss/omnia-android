/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaVerificationCodesTest {
    private fun code(text: String?) = OmniaVerificationCodes.codeIn(text)

    @Test
    fun `finds the code in verification messages`() {
        assertThat(code("G-482913 is your Google verification code.")).isEqualTo("482913")
        assertThat(code("Your WhatsApp code: 123-456\n\nDon't share this code with others")).isEqualTo("123456")
        assertThat(code("Login code: 52814. Do not give this code to anyone, even if they say they are from Telegram!"))
            .isEqualTo("52814")
        assertThat(code("Your Microsoft account security code is 1234")).isEqualTo("1234")
        assertThat(code("Use 739 201 to verify your account")).isEqualTo("739201")
        assertThat(code("CommBank: Your NetBank code is 48291736. Never share it.")).isEqualTo("48291736")
        assertThat(code("Your OTP for login is 9921, valid for 10 minutes")).isEqualTo("9921")
        assertThat(code("Ваш код подтверждения: 4821")).isEqualTo("4821")
        assertThat(code("Tu código de verificación es 553201")).isEqualTo("553201")
        assertThat(code("Google: Andy: 4821 is your one-time passcode")).isEqualTo("4821")
    }

    @Test
    fun `ignores messages that aren't verification codes`() {
        assertThat(code("See you at 1430 tomorrow")).isNull()
        assertThat(code("Your order 123456 has shipped")).isNull()
        assertThat(code("Use promo code SAVE20 for 20% off orders over 1000")).isNull()
        assertThat(code("My postcode is 3000")).isNull()
        assertThat(code("Call me on 0412 345 678, the code is on the door")).isNull()
        assertThat(code("The code costs $1500 to fix")).isNull()
        assertThat(code("Your code will run at 10:30 on 12.11.2026")).isNull()
        assertThat(code("I wrote some code today")).isNull()
        assertThat(code(null)).isNull()
    }

    @Test
    fun `tells a business from a person`() {
        fun automated(name: String, text: String) = OmniaVerificationCodes.isAutomated(name, text)
        assertThat(automated("22395", "Your code is 4821")).isTrue()
        assertThat(automated("Uber", "Your Uber code is 4821")).isTrue()
        assertThat(automated("Google", "G-482913 is your Google verification code.")).isTrue()
        assertThat(automated("Telegram", "Login code: 52814. Do not give this code to anyone")).isTrue()
        assertThat(automated("CommBank", "Your NetBank code is 48291736. Never share it.")).isTrue()
        assertThat(automated("+61 400 000 000", "Use 739 201 to verify your account")).isTrue()
        assertThat(automated("Банк", "Ваш код подтверждения: 4821")).isTrue()
        assertThat(automated("Alice", "The door code is 4821")).isFalse()
        assertThat(automated("Alice", "Your locker pin is 4821")).isFalse()
        assertThat(automated("Alice", "my verification code is 482913")).isFalse()
        assertThat(automated("Alice", "Can you send me the login code? It ends in 4821")).isFalse()
        assertThat(automated("+61 400 000 000", "Gate code 4821")).isFalse()
    }
}
