/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaGeminiKeyCheckTest {
    @Test
    fun `an invalid key is recognised from Google's reason`() {
        val body = """{"error": {"code": 400, "message": "API key not valid. Please pass a valid API key.", "status": "INVALID_ARGUMENT",
            "details": [{"@type": "type.googleapis.com/google.rpc.ErrorInfo", "reason": "API_KEY_INVALID", "domain": "googleapis.com"}]}}"""
        val failed = geminiKeyProblem(400, body)
        assertThat(failed.problem).isEqualTo(OmniaGeminiKeyProblem.Invalid)
        assertThat(failed.detail).isEqualTo("API key not valid. Please pass a valid API key.")
    }

    @Test
    fun `a project without the API is told apart from other refusals`() {
        val disabled = """{"error": {"code": 403, "message": "Generative Language API has not been used in project 1 before or it is disabled.",
            "details": [{"reason": "SERVICE_DISABLED"}]}}"""
        assertThat(geminiKeyProblem(403, disabled).problem).isEqualTo(OmniaGeminiKeyProblem.ApiNotEnabled)
        assertThat(geminiKeyProblem(403, """{"error": {"code": 403, "message": "Requests are blocked."}}""").problem)
            .isEqualTo(OmniaGeminiKeyProblem.NotAllowed)
    }

    @Test
    fun `limits, a missing model and odd answers`() {
        assertThat(geminiKeyProblem(429, "{}").problem).isEqualTo(OmniaGeminiKeyProblem.LimitReached)
        assertThat(geminiKeyProblem(404, null).problem).isEqualTo(OmniaGeminiKeyProblem.ModelNotFound)
        val other = geminiKeyProblem(500, "<html>oops</html>")
        assertThat(other.problem).isEqualTo(OmniaGeminiKeyProblem.Other)
        assertThat(other.detail).isEqualTo("HTTP 500")
        assertThat(geminiKeyProblem(400, """{"error": {"details": "not a list"}}""").problem).isEqualTo(OmniaGeminiKeyProblem.Other)
    }

    @Test
    fun `pasting can't add spaces, line breaks or quotes to a key`() {
        assertThat(cleanGeminiKey(" \"AIzaSyA-bc\nDEF_123\" \n")).isEqualTo("AIzaSyA-bcDEF_123")
        assertThat(cleanGeminiKey("   ")).isEmpty()
    }
}
