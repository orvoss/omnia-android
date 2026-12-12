# omnia

Android client for **omnia** — a personal all-in-one messaging app that brings WhatsApp, Signal, Telegram, Google Messages (SMS/RCS), Instagram, Messenger, Discord and LinkedIn into one inbox, synced across all your devices through [omnia-server](https://github.com/orvoss/omnia-server).

Built with Jetpack Compose and `matrix-rust-sdk`.

## Features

- **Unified inbox**: chats from every bridged network in one list with network badges, network filters, pinned chats, folders (expandable in place with drag-and-drop), archive, low priority, hidden chats, multi-select, and swipe actions.
- **Merged chats & People**: merge a person's chats across networks into a single thread with a "Send via" picker and incoming-network mismatch checks, or browse unified A–Z contact cards in People with in-chat network tabs.
- **Productivity**: reminders, chat snoozing, scheduled messages (Send later), automatic verification-code detection with 1-tap copy pills and notification copy actions, and Note to self.
- **Rich chat experience**: grouped bubbles, per-chat themes and wallpapers, synced light/dark/custom colours and VS Code colour themes (including Material You), media albums, range-based video streaming with custom controls, link previews, Instagram/Facebook reel resolution, and reaction animations.
- **Telegram extras**: bot inline buttons, channel reaction counts, channel post comments (Matrix-backed discussion groups and server fallback), linked channel/group navigation, and ad blocking.
- **Translation**: inline chat and message translation (Telegram, Gemini, or on-device ML Kit) plus outgoing translation.
- **Notifications & reliability**: per-network notification channels with network icons and colours, conversation shortcuts, reaction notifications, cross-device read clearing, kept deleted messages, and bridge health/delivery monitoring.
- **Device relay**: live call relay across devices and cross-device Clipboard Sync (text, images, and files).
- **Privacy**: no third-party analytics (PostHog/Sentry disabled), locked to your omnia server, and self-hosted bug reports.

## Related repositories

| Repository | Purpose |
| :--- | :--- |
| [`omnia-server`](https://github.com/orvoss/omnia-server) | Self-hosted Synapse homeserver, mautrix bridges, and helper services |
| `omnia-android` | This repository — Android client |
| [`omnia-windows`](https://github.com/orvoss/omnia-windows) | Desktop client (Rust + Tauri) |

## Builds & releases

APKs are built for `arm64-v8a` via GitHub Actions:

- **Stable** (`.github/workflows/omnia-release.yml`): signed release APK (`com.orvos.omnia`) built on `v<version>-omnia.<N>` tags and published as a GitHub release.
- **Nightly** (`.github/workflows/omnia-build.yml`): R8-optimised debug APK (`com.orvos.omnia.debug`, titled `omnia .<run>`) built nightly when `main` changes and published as a pre-release (newest 5 kept). Installs side by side with the stable release.

### Local build

Requires JDK 21 and the Android SDK matching `plugins/src/main/kotlin/Versions.kt`.

```bash
./gradlew :app:assembleGplayDebug -Pomnia.abis=arm64-v8a
```

Run the omnia unit tests:

```bash
./gradlew :libraries:omnia:testDebugUnitTest :features:enterprise:impl-foss:testDebugUnitTest
```

See [KNOWN_GAPS.md](KNOWN_GAPS.md) for current feature caveats and limitations.

## Licence

Licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)** — see [LICENSE](LICENSE).

Based on [Element X Android](https://github.com/element-hq/element-x-android), copyright Element Creations Ltd. and New Vector Ltd., used under the terms of the AGPL-3.0.
