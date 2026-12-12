/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.omnia.OmniaDisplayKind
import io.element.android.libraries.omnia.OmniaLoginFieldType
import io.element.android.libraries.omnia.OmniaLoginFlow
import io.element.android.libraries.omnia.OmniaLoginInputField
import io.element.android.libraries.omnia.OmniaLoginStep
import io.element.android.libraries.omnia.OmniaNetwork

open class OmniaNetworkLoginStateProvider : PreviewParameterProvider<OmniaNetworkLoginState> {
    override val values: Sequence<OmniaNetworkLoginState>
        get() = sequenceOf(
            aState(
                OmniaLoginContent.Flows(
                    flows = listOf(
                        OmniaLoginFlow("phone", "Phone number", "Log in with a code sent to your phone"),
                        OmniaLoginFlow("qr", "QR code", "Scan a QR code with another device"),
                    ),
                    recommended = "phone",
                )
            ),
            aState(OmniaLoginContent.Input(aUserInputStep())),
            aState(OmniaLoginContent.Display(aDisplayStep(OmniaDisplayKind.Qr, "https://example.org/link/abc"))),
            aState(OmniaLoginContent.Display(aDisplayStep(OmniaDisplayKind.Code, "ABCD-1234"))),
            aState(OmniaLoginContent.Complete("")),
            aState(OmniaLoginContent.Error("The bridge isn't answering")),
        )

    private fun aState(content: OmniaLoginContent) = OmniaNetworkLoginState(OmniaNetwork.WhatsApp, content, eventSink = {})

    private fun aUserInputStep() = OmniaLoginStep.UserInput(
        loginId = "login",
        stepId = "phone",
        instructions = "Enter your phone number and password.",
        fields = listOf(
            OmniaLoginInputField(OmniaLoginFieldType.PhoneNumber, "phone", "Phone number", "With the country code", "", false, "^\\+\\d+$", emptyList()),
            OmniaLoginInputField(OmniaLoginFieldType.Password, "password", "Password", "", "", false, null, emptyList()),
        ),
    )

    private fun aDisplayStep(kind: OmniaDisplayKind, data: String) = OmniaLoginStep.DisplayAndWait(
        loginId = "login",
        stepId = "wait",
        instructions = "Open the app on your other device and link a new device.",
        kind = kind,
        data = data,
        imageUrl = null,
        canCancel = true,
    )
}
