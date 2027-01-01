# omnia-android

Omnia for Android: a fork of Element X Android, the client for the Omnia server
(Synapse + mautrix bridges).

## Omnia facts

- Server config (homeserver URL, server name, account-data namespace, KLIPY API key, and Firebase options) is configured
  at runtime via `/_omnia/provision/client-config` and cached in SharedPreferences (`OmniaServer` / `OmniaServerConfigStore`).
  Never hardcode personal URLs, domains, namespaces, or API keys in this repo. Bridge bots are `@<network>bot:<server_name>`.
- Networks: WhatsApp, Signal, Telegram, Google Messages, Instagram (`@instagrambot`, mautrix-instagram), Messenger
  (`@metabot`, the Meta bridge, `OmniaNetwork.Meta`), Discord, LinkedIn.
- UI capitalisation (all omnia apps): write `omnia` in lowercase wherever it shows to the user. Use **Title Case**
  (minor words like `and`, `in`, `on`, `of`, `over`, `the`, `to` lowercase unless first or last) for settings row titles,
  toggle/option labels, section headers, permission row titles, and comma-separated settings summary lists (e.g.
  `Clipboard Sync`, `Always-On Status Notification`, `Start on Device Restart`, `Colours and Chat Style`, `Sounds,
  Networks, Mentions`). Use **sentence case** for descriptions, hints, button labels, toasts, and notification bodies,
  keeping feature/setting names in Title Case when referenced.

## Git

- `origin` = `orvoss/omnia-android`, branch `main`.
- `upstream` = `element-hq/element-x-android`, branch `develop`. Pull updates with
  `git fetch upstream && git merge upstream/develop`.
- Keep the diff against upstream small so merges stay easy: prefer new files/modules and small,
  clearly marked hooks into upstream code over rewriting upstream files.
- Git LFS objects (screenshot test PNGs, some test assets) were not copied; only the pointers are.
  Screenshot tests won't run. Don't commit new LFS files.

## Building

- Two channels (owner, 2026-11-21): **stable** (signed releases, only when the owner says "release") and **nightly**.
  Pushing to `main` doesn't build: work queues on `main` until the next nightly or release.
- Nightly: builds run on GitHub Actions (`ubuntu-latest`): `.github/workflows/omnia-build.yml`
  builds an arm64 gplay debug APK at 02:00 Sydney time when `main` has changed (besides docs) since the last nightly, and
  when run by hand ("Run workflow", for a nightly straight away); it runs the Omnia unit tests and publishes a
  pre-release tagged `debug-<run number>` and titled `omnia .<run number>`, keeping the newest 5, its notes listing
  `main`'s commits since the previous one. A push only builds a `Fix CI:` commit. A build isn't
  published if `main`'s workflow files changed while it ran (the Actions token can't tag an older commit whose workflow
  files differ from main's: HTTP 403).
- Stable: pushing a tag `v*` runs `.github/workflows/omnia-release.yml` on `ubuntu-latest`, which builds the optimised gplay
  release APK (package `com.orvos.omnia`, no `.debug`), signs it with Omnia's release key (repo secrets
  `OMNIA_RELEASE_*`; `signingConfigs.omniaRelease` in `app/build.gradle.kts`) and publishes a normal GitHub release,
  its notes listing `main`'s commits (`--first-parent`, an upstream merge is one line) since the previous `v*-omnia.*` tag.
  Tag only when the owner asks for a release; the next N is one more than the newest `v*-omnia.N`.
  Tag `v<app version>-omnia.<N>` (app version from `Versions.kt`, e.g. `v26.10.0-omnia.1`; Element's own `v26.10.0`
  tags come in with upstream merges). Keep the release keystore backed up securely off GitHub; losing it means release builds can't update.
- After publishing, CI also runs the `features:home:impl`, `features:messages:impl`, `appnav` and `libraries:push:impl` unit tests
  without blocking the release; check that step after changing the chat list, the chat screen or room opening.
- CI passes `-Pomnia.optimizedDebug=true`, which builds the debug APK with R8 and not debuggable (same package and
  key), because the plain debug build is laggy on the phone.
  It also passes `-Pomnia.abis=arm64-v8a` (`app/build.gradle.kts`), so only the published arm64 APK is packaged, not all
  four ABIs plus the universal one.
- Failed builds: a `notify` job posts the run to the optional `OMNIA_FAILURE_WEBHOOK` secret when configured. Without the secret it does nothing.
- Upstream GitHub workflows, `.github/actions`, `.github/ISSUE_TEMPLATE`, `.github/pull_request_template.md`,
  `.github/{dependabot.yml,renovate.json5,release.yml}`, Element docs (`docs/`, `CONTRIBUTING.md`, `CHANGES.md`,
  `AUTHORS.md`, `CODEOWNERS`, `LICENSE-COMMERCIAL`), `fastlane/`, `screenshots/`, `.maestro/`, `enterprise/` + `.gitmodules`,
  and `appicon/{element,enterprise}` have been removed so the repo stays clean. After each upstream merge, remove any
  restored or newly added upstream workflows or Element X repo chrome (keep only `.github/workflows/omnia-*.yml` and
  `LICENSE`).
- License is AGPL-3.0: anyone given an APK must be able to get the source.

## Account data formats

Every `<namespace>.*` format is specified in omnia-server's `docs/ACCOUNT_DATA.md` (for the desktop
clients). Update it when changing a format, and bump its version if older readers would break. Stores write with
`setOmniaAccountData` and their `SHAPE` (`libraries/omnia/OmniaAccountDataKeep.kt`), which keeps keys this app doesn't
know: add a new key to the store's `SHAPE`, or it can't be removed again.

## Known gaps

`KNOWN_GAPS.md` lists what each Omnia feature doesn't do yet. Update it when a feature ships with a gap or a gap is
fixed.

## Omnia changes to upstream

Marked with `// Omnia:` comments. Keep this list current.

- `plugins/.../BuildTimeConfig.kt`: package `com.orvos.omnia`, name "omnia" (always lowercase everywhere
  it shows: app name, release titles, Omnia's own strings), `ELEMENT_LINKS_ENABLED = false` (don't claim `*.element.io` links).
- Element X branding cleanup: `app/src/main/res/values/omnia_strings.xml` overrides remaining user-facing Element strings
  (welcome title, notification sound preset names, legacy call/Element Call strings) without editing upstream `localazy.xml`;
  `RustMatrixAuthenticationService.kt` sets `initialDeviceName = "omnia Android"`; `DefaultApplicationInfoLogger.kt` logs
  `orvoss/omnia-android` instead of `element-hq/element-x-android`; `appicon/{element,enterprise}` removed (`settings.gradle.kts`,
  `app/build.gradle.kts`, `tests/uitests/build.gradle.kts` use `:appicon:omnia` only).
- `features/enterprise/impl-foss/.../DefaultEnterpriseService.kt`: uses runtime `OmniaServer` (configured on sign-in or
  bootstrapped seamlessly from an existing session via `/_omnia/provision/client-config`; locked to the local test server
  in `-Pomnia.e2eHomeserver` builds); bug reports (rageshakes) go to the configured omnia server (`<homeserver>/_omnia/rageshake/api/submit`,
  never to Element); `BuildTimeConfig.BUG_REPORT_APP_NAME` is `omnia-android` (empty turns them off).
- `appicon/omnia` (new module) replaces `appicon/element` in `app/build.gradle.kts`: the gradient "O"
  (`drawable-nodpi/ic_launcher_art.png`, 240px, inset in `ic_launcher_foreground.xml`) on white, with a vector ring for
  themed icons. Omnia artwork in `app/src/main/res`: `drawable/ic_notification.xml` (the O as a ring; overrides
  designsystem's), `drawable-hdpi/onboarding_logo.png` (shown on the sign-in screen by
  `DefaultOnBoardingLogoResIdProvider`, clipped round in `OnBoardingView`), `drawable/omnia_splash_icon.xml` (the O on
  white; set in `values*/themes.xml`).
- `libraries/omnia` (new module): Omnia-only code, e.g. `OmniaNetwork` (which bridge a room or user
  belongs to), `NetworkBadge`, `sortedByLatestMessage`. Used by the room list (`features/home/impl`:
  `RoomListRoomSummary.network`/`latestEventTimestamp`, set in `RoomListRoomSummaryFactory`, badge drawn in
  `RoomSummaryRow`). `NetworkBadge` is a rounded square in the app's colours with its white logo (`res/drawable`).
- Threads: `@SessionCoroutineScope` runs on the main dispatcher, so Omnia work launched on it (chat list arranging,
  `OmniaLiveSync`, `OmniaMessageTimes` look-ups) uses `CoroutineDispatchers.computation`. Hidden checks over many chats
  use `OmniaHiddenIndex`.
- Chat list order ignores joins, room changes and bridge housekeeping: `countsForChatOrder` (`BridgeNoise.kt`) sets
  `RoomListRoomSummary.omniaLatestIsMessage`; otherwise `omnia/OmniaMessageTimes` gives the last message time (the newer of
  the one kept per session in SharedPreferences and the server's, else looked up in the room's timeline with
  `omniaPageBack` (`OmniaTimelinePaging.kt`, also the Stories loader's: one collection for the whole read; a timeline
  already at the room's start, which the SDK refuses to paginate, counts as reached, so a bridge's new empty chat is
  "no message" and goes to the bottom); a failed look-up is retried after a minute). The SDK takes a bridge's edit of an old message for the latest message, at the edit's time; when the room map
  has seen past it but has an older time for the chat, the map's is used (`OmniaMessageTimes.messageTime`; Google
  Messages' image edits after a new login, 2026-11-14). A chat the room map doesn't know yet (published every 2 minutes) and whose latest event isn't a
  message sorts as having none (bottom) while it's looked up (`OmniaMessageTimes.timeOf`; a Google Messages relogin's
  hundreds of new empty rooms sat at the top, 2026-11-20). An invite sorts by its time, is never looked up, but
  that time isn't kept as a message's (it kept a bridge's new empty chat at the top; kept times before version 2 were
  dropped once).
- Room map (`libraries/omnia/OmniaRoomIndex.kt`): account data `<namespace>.rooms` (`{"version": 1, "rooms":
  {"<room>": {"n": "<bridge>", "t": <ms>}}}`), written by omnia-server's status service from the bridges' `m.bridge` state
  and message times. `RoomListDataSource.withServerNetworks` takes its network over the members' guess;
  `OmniaMessageTimes` its last message time; refreshed by `OmniaLiveSync`.
- Chat list sections: a "Low priority" header is drawn inside the first low priority chat's item (`RoomListContentView`).
- Chat list (`features/home/impl`): `RoomListDataSource` only has one-line hooks into `omnia/OmniaRoomListArranger.kt`
  (its `omnia` property: `arrange`, `updateFilter`, `spaced`, `roomsToSubscribe`, `pinnedSummaries`, `unreadCount`...), which
  does everything below. It loads every room (page size `Int.MAX_VALUE`; in the plain
  inbox only the room window, `omnia/OmniaRoomWindow.kt`: the room map's newest 150 chats a page at a time, plus favourites,
  unread chats, invites, merged chats' rooms and those of the SDK's 50 most recent newer than its cutoff, as an `Identifiers` filter (older
  ones would change it on every first-sync batch, restarting the SDK's list; the next page waits until 90% of the window
  has loaded, `omniaWantsNextPage`); chats older than its
  cutoff wait for their page; `omniaLoadAllRooms` turns it off for the merge picker) and
  sorts (favourites, normal, low priority; each by latest message), hides archived chats and filters by
  network in `emitArranged`. `omnia/OmniaRoomListFilter` holds the network/archived selection;
  `omnia/OmniaArchive` stores archived chats in account data `<namespace>.archived`. Chips are
  in `filters/NetworkFilterChip.kt`, added in `RoomListFiltersView`; Low priority/Archive are in
  `RoomListContextMenu`; state/event/presenter classes have small hooks.
- Chat screen (`features/messages/impl`): `TimelinePresenter` gets the SDK's items through `omnia/OmniaTimelineInputs` (one
  hook: arranged, Telegram extras, deleted messages from the server); `MessagesPresenter`'s omnia parts are
  `omnia/OmniaMessagesPresenter` (`present`, put into the state by `MessagesState.withOmnia`, and `handleAction`);
  `TimelineItemEventRow`'s are in `timeline/components/OmniaEventRowParts.kt`. `TimelinePresenter` (and
  `PinnedMessagesListPresenter`) passes the SDK's items through `arrangedForOmnia` (`libraries/omnia/TimelineOrder.kt`: send order, rebuilt day dividers with the first message's time (`VirtualTimelineItem.DayDivider.omnia`), a time-only divider after an hour's gap within a day (`OMNIA_TIME_GAP_MILLIS`, shown smaller by `TimelineItemDaySeparatorView`, skipped by `FloatingDateBadge`; not in the pinned list), bridge noise
  hidden); `TimelineItemEventFactory` uses `omniaMessageShieldProvider` (no "not encrypted" mark on imported
  history; no device/identity warnings on bridged messages: bridge users' or `fi.mau.double_puppet_source`). Read receipts from bridge bots are
  left out in `TimelineItemEventFactory.computeReadReceiptState`. Chat previews hide bridge noise (`isBridgeNoise`) in `RoomListRoomSummaryFactory`.
  Bridge noise includes Telegram ads (`libraries/omnia/OmniaTelegramAds.kt`: ad markings, Telegram senders only;
  notifications through `isBridgeNoiseNotification`).
  The Telegram bridge bot's copies of Telegram's sponsored messages ("Sponsored message - VIEW CHANNEL",
  `OmniaTelegramAds.sponsoredIn`) are ads too, and can be reported (`OmniaNetwork.isReportableAdSender`; omnia-server's
  `telegram_sponsored` push rule).
  Ad blocking (`libraries/omnia/OmniaReportedAds.kt`, account data `<namespace>.reported_ads`: reported
  ads, "not ads", `hide_marked`): `OmniaTelegramAds.markerIn` finds the markings (hashtags, erid, phrases, "реклама" +
  tax id; omnia-server's push rules mirror the lists); "Report as ad" (`TimelineItemAction.OmniaReportAd`,
  `messages/impl/omnia/OmniaReportAd.kt` dialog from `MessagesView`, saved by `MessagesState.omniaReportAd`) stores the
  ad's words, ticked links and event id. The process-wide `OmniaAdFilter.reasonFor` decides (in `isBridgeNoise`;
  `OmniaNoiseCache` also records `OmniaAdFilter.recentlyHidden`, and with `TimelinePresenter` redoes it when
  `OmniaAdFilter.current` changes; `RoomListDataSource.observeOmniaReportedAds` rebuilds the previews; notifications
  through `reasonForNotification`, loaded by `OmniaNotificationRules.read` when the app starts for a push). Settings →
  App settings → Ad blocking (`OmniaAdBlockingDialog`, `PreferencesRootState.omniaAdSettings`/`omniaRecentlyHiddenAds`).
- Verification codes (`libraries/omnia/OmniaVerificationCodes.kt`: `codeIn` finds a one-time code, a keyword plus a
  4-8 digit number, not promotions or postcodes; `copy` puts it on the clipboard marked sensitive): a chat whose latest
  message is one (`RoomListRoomSummary.omniaCode`, set by `OmniaRoomListArranger`, cached per preview; not the user's own)
  is only in the Codes list (`OmniaView.Codes`, sync id `codes`; not the inbox, its unread count, pinned, folders or Low
  priority), except a real conversation (owner, 2026-12-22): pinned, in a folder or the user has sent a message in it, and
  the code isn't a business's (`OmniaVerificationCodes.isAutomated`, `omniaCodeIsAutomated`: a short code, "your <sender>",
  one-time code wording; never a group or a chat merged across networks)
  (`omnia/OmniaChatsSentIn.kt`: the server's `/messages` filtered to the user as sender, answers kept in SharedPreferences
  `omnia_sent_in_*`; a "no" is asked again after a newer event), until a message that isn't a code;
  notifications are unchanged. Its row has a copy pill (`omnia/OmniaCodeChip.kt`, from `RoomSummaryRow`), and its
  notification a "Copy 123456" button (`push/impl/omnia/OmniaCopyCode.kt`, `OmniaCopyCodeReceiver`, added in
  `NotificationCreator`).
- Make task (`messages/impl/omnia/OmniaMakeTask.kt`): "Make task" (`TimelineItemAction.OmniaMakeTask`, by Copy text;
  messages with text or a caption, not in the pinned list) opens the To-Do app's quick add (`<todo-package>`,
  `ACTION_SEND` aimed at it) with the text, the sender and network, and a `matrix:` link to the message (in a merged
  chat, its own network's room; `MessagesState.omniaMessageLinkOf`); a toast when To-Do isn't installed.
- Merged chats (`libraries/omnia`): `OmniaMergedChats` stores merges in account data
  `<namespace>.merged_chats` (`{"chats": [{"rooms": [main, ...]}]}`). `JoinedRoomLoadedFlowNode`
  (appnav) builds the room graph from `mergedRoom(...)`, a `JoinedRoom` whose `liveTimeline` is a `MergedTimeline`
  (interleaves the rooms, routes actions to the message's room, sends to the "Send via" room), so everything
  that uses the live timeline works on merged chats. The chat list combines them in `RoomListDataSource`
  (`combinedByMergedChats` + `omnia/OmniaMergedChatSummary`); "Merge with another chat"/"Unmerge" are in
  `RoomListContextMenu` (the picker of a merged chat also lists its rooms to take one out, `OmniaMergedChats.takeOut`), the picker is `omnia/OmniaMerge*` (suggestions from `MergeSuggestions.kt`; the best one is also in the chat menu,
  `ContextMenu.Shown.suggestedMergeRoomId`, `RoomListEvent.MergeChatWith`), shown from `HomeView`. "Find chats to merge"
  (profile menu, `OmniaHomeMenu.onFindMerges`) opens `omnia/OmniaMergeReview*` (`OmniaMergeState.review`, presented by
  `OmniaMergePresenter`): every chat loaded, grouped by shared `mergeKeys` (`mergeReviewGroups`), one chat per network (a
  network's duplicates, e.g. two logins' rooms, keep only the newest; a merged chat counts with all its networks), each
  group with tick boxes, Merge (`OmniaMergedChats.mergeAll`) and "Not the same" (kept in SharedPreferences
  `omnia_merge_review`, this phone only). The composer's network picker is `messages/impl/omnia/OmniaSendVia.kt`, hooked into
  `MessagesState`/`MessagesPresenter`/`MessagesView`. `OmniaFilterChip` lives in `libraries/omnia`. Each message of a
  merged chat shows its network (`MergedTimeline.networkOf`, `LocalOmniaMessageNetwork` provided in `MessagesView`, badge
  drawn in `TimelineItemEventRow`), toggled by "Show networks" on the Send via bar (SharedPreferences `omnia`); the bar itself is hidden or shown from the chat's ⋮ menu (`OmniaSendViaState.showBar`, `OmniaChatMenu`).
  Replying makes the replied message's room the Send via room. Sending a new message on another network than the one the
  other person last wrote on (`MergedTimeline.latestIncomingRoom`: not your messages, bridge bots' or bridge noise) asks
  first, offering theirs (`omniaCheckedSendVia` in `OmniaSendVia.kt`, wrapping the composer's state in `MessagesView`);
  after "Send anyway" it doesn't ask again for that pair while the chat is open. `OmniaMergedRoom` combines typing notices and members (main
  room's first) from all the chat's rooms, and opens a focused timeline (permalink, reply's original) from whichever room
  has the event (also its thread look-up, `threadRootIdForEvent`, which a notification's jump to a message starts with); the header shows their networks (`MessagesViewTopBar.omniaNetworks`). Pin and Low priority change every
  room of a merged chat (`RoomListPresenter`), as the list shows the main room's.
- Folders (`libraries/omnia/OmniaFolders.kt`): stored in account data `<namespace>.folders`
  (`{"folders": [{"id", "name", "rooms": [...]}]}`). `RoomListDataSource` shows a folder as one entry
  (`groupedIntoFolders` + `omnia/OmniaFolderSummary`, `RoomListRoomSummary.omniaFolder`) in the unfiltered inbox.
  Tapping a folder expands it in place (`OmniaRoomListFilter.expandedFolders`, `flattenExpandedFolders` in
  `OmniaFolderSummary.kt`: child rows carry `RoomListRoomSummary.omniaFolderParentId` and render indented under the
  folder row; an expanded pinned folder appears at the top of the list); `OmniaChatDrag.kt` adds long-press-then-drag
  to drop a chat or multi-selection into a folder, out of an expanded folder to the plain list, or onto the pinned strip
  (`RoomListEvent.ToggleFolderExpanded`, `OmniaDropIntoFolder`, `OmniaDropPin`, `OmniaDropRemoveFromFolder`).
  `omnia/OmniaFolders*` has the presenter, picker, menu and header; hooks in `RoomListContentView`, `RoomSummaryRow`,
  `OmniaPinnedChats`, `RoomListContextMenu`, `HomeView` and the room list state/event/presenter. A pinned folder
  (`"pinned": true`) sorts with the pinned chats (`folderSummary` sets `isFavorite`) and expands in place when tapped.
  Muting a folder (`"muted": true`) mutes its chats' rooms with `NotificationSettingsService.muteRoom` (and restores the
  default when unmuted, removed or deleted), in `OmniaFoldersPresenter`.
- Hidden chats and folders (`libraries/omnia/OmniaHidden.kt`): account data `<namespace>.hidden`
  (`{"rooms": [...], "folders": [...]}`). `RoomListDataSource` leaves them out of every list except the Hidden view
  (`OmniaRoomListFilter.hiddenOnly`), and `RoomListSearchDataSource` / `GlobalSearchPresenter` out of chat and message
  search. Message search adds the server's results (Synapse `/search`, unencrypted chats' whole history) after the SDK's:
  `withOmniaServerSearch` (`libraries/omnia/OmniaServerSearch.kt`) wraps the `MessageSearch` in `GlobalSearchPresenter`.
  Message results highlight the query (`omnia/OmniaSearchHighlight.kt`, from `GlobalSearchView`).
  The server also keeps push rules for hidden chats and silenced networks (omnia-server's status service), so those
  pushes aren't sent; the app's own filtering stays. Search results show network badges (`OmniaBadgedAvatar` in `GlobalSearchView`). Bottom bar is Beeper's
  (`omnia/OmniaBottomBar.kt`, used by `HomeView` instead of Element's Chats/Spaces bar): a round filter button, a pill with
  the lists the user picked (`OmniaBarViews`, up to 4 `OmniaView`s in the user's order, synced as account data
  `<namespace>.bottom_bar` by `libraries/omnia/OmniaBottomBarLayout.kt`, reached through
  `OmniaLiveSync.bottomBarLayout` and `RoomListState.omniaBottomBarLayout`; SharedPreferences `omnia` keeps the last one)
  and a Spaces button, and a
  round search button; no unread count. The Spaces button opens `omnia/OmniaSpacesSheet.kt` (every `OmniaView`: Inbox,
  Archive, Reminders, Send later, Requests, Low priority; not Hidden unless it's in the bar: holding the title opens it,
  `OmniaHomeMenu.onHidden`; the networks with chats; Edit picks
  the bar's lists, also from a long press on the bar). Matrix spaces and "New space" are in their own
  `OmniaMatrixSpacesSheet`, from "Matrix spaces" in the title's menu (`OmniaHomeMenu.onMatrixSpaces`). The shown list is `OmniaRoomListFilter.view`, applied in
  `RoomListDataSource.emitArranged`.
  Archive is also in the title's menu. Settings isn't in the sheet (it's in the profile menu). The bar's default lists
  are Inbox, Archive, Reminders and People (not Hidden, which would show there are hidden chats); the Spaces button
  is a grid. The filter chips' Favourites is labelled "Pinned". Hide/Unhide in `RoomListContextMenu` and the folder menu.
- Pinned chats (the chat menu calls favourites "Pin"): favourites are taken out of the inbox list (`RoomListDataSource.pinnedSummaries`,
  `RoomListContentState.Rooms.omniaPinned`) and drawn as circles by `omnia/OmniaPinnedChats` (one row; up to 4 share the width, centred when fewer; more scroll sideways) (unread: accent ring, bordered count badge, bold name and the latest
  message in a bubble over the circle), inside the list's first
  (banner) item in `RoomListContentView` so room indexes don't move. Pinned folders are circles there too.
- Beeper look: `libraries/omnia/OmniaColors.kt` has `omniaSemanticColors` (Element's colours with the green accent
  made purple), returned by `DefaultEnterpriseService.semanticColorsFlow`, so the whole app uses it. Your own messages
  are purple (`messageFromMeBackground` in designsystem `ColorAliases.kt`) with white content: `MessageEventBubble`
  wraps them in `ProvideCompoundColors` (new, in compound `ElementTheme.kt`) with `onOmniaBubbleColors()`. Bubbles
  are rounder (`BUBBLE_RADIUS` 20dp); the chat list has thin dividers starting at the text (`RoomListContentView`) and
  dark mode is a violet-tinted near-black with surfaces of the same hue (`OmniaDark` in `OmniaColors.kt`, also the
  incoming bubble's dark grey in `ColorAliases`). The chat list's top bar is Beeper's (`HomeTopBar.omniaMenu`; with the filters row hidden it sets the scroll
  behaviour's `heightOffsetLimit` to 0, else the list can't scroll down;
  `omnia/OmniaHomeMenu.kt`): no gradient, "Inbox ⌄" opens Inbox/Archive, then the health dot, compose and the user's picture
  (`OmniaProfileMenu`: Accounts, Settings with Element's red dot, NSFW mode, Matrix spaces) on the right. The home title is
  the shown list's name (`HomeTopBar.omniaTitle`, set in `HomeView`, at `fontHeadingMdBold`); chat list rows are 72dp
  with Element's 52dp avatars (18dp network badges), a 17sp name and a one-line 15sp preview (`RoomSummaryRow`, like WhatsApp and Telegram; the time stays grey
  when unread, the badge marks it; no "Name:" before a message in a chat named after its sender,
  `RoomListRoomSummaryFactory.isNamedAfterSender`); a new day's divider in a chat is a small grey pill (`TimelineItemDaySeparatorView`); unread chats, unless muted, have a bold name and bright preview
  (`RoomSummaryRow`).
- Colours and chat style (Settings → App settings, `OmniaAppearanceDialog` in `libraries/omnia/OmniaAppearanceView.kt`,
  hooked into `PreferencesRootView`): accent, both bubbles, dark/light backgrounds and "Show message times", kept in
  SharedPreferences `omnia_appearance` by `OmniaAppearance` (designsystem `theme/OmniaAppearance.kt`, loaded in
  `ElementXApplication`), synced through account data `<namespace>.appearance` by `OmniaAppearanceSync`
  (`libraries/omnia`, refreshed by `OmniaLiveSync`; newest `changed_at` wins). Light or dark syncs too (`OmniaAppearanceSettings.mode`, `OmniaMode`; owner, 2026-11-20): picking it in Settings saves it there, and `ElementThemeApp` applies a synced one to Element's setting. `ColorAliases` bubble colours read it; `omniaSemanticColorsFlow()` (`OmniaColors.kt`) builds the
  theme from it for `DefaultEnterpriseService.semanticColorsFlow`. Text in a bubble of any colour stays readable
  (`onOmniaBubbleColors(bubble)`, `needsOmniaBubbleContrast`, in `MessageEventBubble`).
- Chat themes (Google Messages'; a chat's ⋮ menu → "Chat theme", `OmniaChatMenu`): `libraries/omnia/OmniaChatThemes.kt`
  (account data `<namespace>.chat_themes`, `{"rooms": {"<main room>": {"color": "#RRGGBB", "wallpaper":
  "mxc://..."}}}`, refreshed by `OmniaLiveSync`) and `OmniaChatPalette.kt` (Material You's colour utilities from
  `com.google.android.material`, restricted API: `SchemeContent` tones for the bubbles, background and accent; a photo's
  colour from `QuantizerCelebi` + `Score`). The chat screen (`messages/impl/omnia/OmniaChatTheme.kt`, presented by
  `OmniaMessagesPresenter`, `MessagesState.omniaChatTheme`) is wrapped in `OmniaChatThemed` in `MessagesView`: the photo
  behind the screen (the Scaffold see-through, `omniaChatContainerColor`), `ProvideCompoundColors` with the theme's accent
  and background, and `LocalOmniaChatBubbleColors` (designsystem `theme/OmniaChatBubbleColors.kt`), which the bubble
  aliases `messageFromMeBackground`/`messageFromOtherBackground` read first (so they're `@Composable` getters now).
  Picker: `OmniaChatThemeSheet` (presets, Photo, Default).
- VS Code colour themes (T3 Code's format; the Theme section of Colours and chat style, `libraries/omnia/OmniaThemePicker.kt`: a grid of
  cards like T3 Code's theme picker, each previewing the theme as shaded orbs of its background and accent, two (light and
  dark) for omnia's own colours, the selected one ringed in the accent):
  `OmniaVsCodeThemes` reads a theme's JSON (JSONC, `include`, `tokenColors`) or a `.vsix` (zip, `extension/package.json`'s
  `contributes.themes[].path`); imported themes sync as account data `<namespace>.themes` (`OmniaSyncedThemes`, `OmniaSyncedThemesTest`: unique by
  trimmed name, stored order kept, built-in names never listed, at most 100, unknown keys kept per `OmniaAccountDataKeep`; the
  picker's list is `OmniaSyncedThemes.themes`, re-read by `OmniaLiveSync`; removing the selected one clears `appearance.theme`;
  the selected one stays offered if unlisted). "Save as a new theme…" under the cards (`OmniaSavedTheme`, its name dialog
  `OmniaSaveThemeDialog`, `OmniaSavedThemeTest`) adds the theme in use with the picked colours written in (ACCOUNT_DATA.md
  `themes`; omnia's own colours as a two-half theme with its defaults filled in; Material You as a snapshot), then
  selects it and clears the picked colours. `filesDir/omnia_themes` (`OmniaThemeLibrary`) keeps each import's full file, and
  its themes were added to the synced list once (`OmniaThemeMoveOver`, flag in SharedPreferences `omnia_themes_sync`). Themes that come
  with omnia are `OmniaBuiltInThemes`, listed first and not removable: T3 Code mobile's (T3 Code, Material You, T3 Chat,
  Grove, Ocean, Ember, Iris; palettes copied from T3 Code's `themePalette`, oklch to hex) and T3 Code's Dracula PyCharm, from
  its design sheet. T3's themes have a light and a dark half (`OmniaVsCodeColors.dark`, `forMode`; synced as `theme.dark`),
  so they follow Element's light/dark/system setting instead of forcing a mode; composables read the shown half's colours
  with `omniaThemeRoles()`. Material You (designsystem `theme/OmniaMaterialYou.kt`, Android 12+) is Material 3's dynamic
  colour schemes, built again from this phone's wallpaper whenever the theme is loaded or saved (`OmniaAppearance`). The selected one is
  `OmniaAppearanceSettings.theme` (designsystem `theme/OmniaVsCodeColors.kt`: only the keys omnia reads, `KEYS`, and the
  highlighter's token colours; synced as `appearance`'s `theme`). `OmniaThemeRoles` fills missing keys from related ones,
  then Compound's default, and keeps text readable (contrast); `omniaSemanticColorsFromTheme` (`OmniaColors.kt`) maps
  them onto Compound's tokens for both modes, and `omniaForcedTheme` (`OmniaThemeMode.kt`, from `ElementThemeApp`) forces
  a one-mode theme's mode; `OmniaThemeSelectionColors` sets selection and handle colours. The accent is the
  first colourful one of button, progress bar and badges (Dracula's button is grey); buttons keep `button.background`.
  Bubble defaults (`ColorAliases`), the focus flash (find match colour, `MessageEventBubble`) and code blocks follow it:
  `CodeBlockNode.language` (`omniaCodeLanguage` in `DefaultHtmlMessageParser`) and `OmniaCodeHighlight` (htmlrenderer
  api; no grammars, comments/strings/numbers/keywords/types/functions of common languages) in `HtmlMessageContent`'s
  `CodeBlockView`, only with a theme. Test: `OmniaVsCodeThemesTest` with Dracula's real theme
  (`src/test/resources/omnia-themes`, MIT).
- WhatsApp Stories (`omnia/OmniaWhatsAppStories.kt`, `OmniaStoriesRow.kt`, `OmniaStoryViewer.kt` in home impl): in the
  WhatsApp space (`OmniaRoomListFilter.selected`), `OmniaStoriesPresenter` (from `RoomListPresenter`,
  `RoomListContentState.Rooms.omniaStories`) reads the last day's messages of the bridge's "WhatsApp Status Broadcast"
  room (`isOmniaWhatsAppStatusRoom`, left out of the lists by `OmniaRoomListArranger`); `RoomListContentView` draws the
  circles above the pinned ones; seen statuses in SharedPreferences `omnia_stories` (`OmniaSeenStories`). Videos play
  with media3 (added to home impl's dependencies with Coil and matrixmedia api).
- Beeper's chat header and composer: `MessagesViewTopBar` (network badge on the avatar, `MessagesState.omniaNetworks`
  from `OmniaMessagesPresenter`, names under the title), `TextComposer` (plain "+", `OMNIA_COMPOSER_BORDER`). In a
  coloured bubble `MessageEventBubble` provides `LocalOmniaBubbleContentColor`: mention pills are recoloured
  (`MentionSpan.omniaRecolor`, from `TimelineItemTextView`) and the voice play button inverts (`TimelineItemVoiceView`).
  `OmniaOwnBubblesPreview` shows your
  own bubbles with each kind of content.
- Beeper's chat layout (`TimelineItemEventRow`, `MessageEventBubble`, `BubbleState`): the sender's name above a group, their
  avatar beside its last message (in DMs too, like Instagram; DMs show no name, nor do chats named after the sender, `omniaIsNamedAfterSender`, as a
  bridged DM is 3 members and not marked direct; `BUBBLE_INCOMING_OFFSET` leaves room), no tails: a group's bubbles join with
  6dp corners on the sender's side, like Google Messages' (`omniaGroupedShape`), and no times in
  bubbles unless turned on, tapped, failed or edited (`omniaHidesTime`).
- Chat names and photos for omnia only (`libraries/omnia/OmniaChatOverrides.kt`, account data
  `<namespace>.chat_overrides`, `{"rooms": {"<main room>": {"name", "avatar"}}}`; the photo is uploaded to
  omnia's server only). Applied in the chat list and search (`omnia/OmniaChatOverrideSummary.kt` from
  `RoomListDataSource`/`RoomListSearchDataSource`, which also finds chats by their new name; `OmniaMergePresenter`;
  `GlobalSearchPresenter.withOmniaChatOverride` for message search), the chat screen and room details (`omniaOverriddenRoom`, the outermost
  room wrapper in `JoinedRoomLoadedFlowNode`) and notifications (`OmniaNotificationRules.chatName`/`chatPhoto`). Rename/Change
  photo/Reset are in `RoomListContextMenu` (`RoomListEvent.SetChatName`/`SetChatPhoto`, `omnia/OmniaChatPhoto.kt`, which turns the photo upright by its
  EXIF orientation: `exifinterface` added to home impl's dependencies).
- Link previews (`libraries/omnia/OmniaLinkPreviews.kt`, `messages/impl/omnia/OmniaLinkPreviewViews.kt`): a plain text message
  with a link shows a card (image, title, description, site) under the text inside its bubble. The preview is the
  bridge's `com.beeper.linkpreviews` in the event JSON (`linkPreviewsIn`, from `event.debugInfo.originalJson`; an empty
  array means none; `beeper:image:encryption` becomes `MediaSource.json`); with no such key the first http(s) link of the
  body (`previewUrlIn`; not matrix.to/`matrix:`, not a reel) is asked of the homeserver's `v1/media/preview_url`
  (`DefaultOmniaLinkPreviews`, session scoped, in-memory cache, failures and 403/404 retried after 10 min; no card when the
  server has URL previews off). Hooked in `OmniaWithCommentsFooter` (`OmniaTelegramComments.kt`, which wraps the bubble's
  content: `OmniaWithLinkPreview`, now taking the row's `onLongClick`), `MessagesState.omniaLinkPreviews` (from
  `OmniaMessagesParts.linkPreviews`) provided as `LocalOmniaLinkPreviews` in `MessagesView`, whose card tap goes through
  `omniaOnLinkClick`. Not shown in the pinned list or for deleted messages, notices or emotes.
- Reels (`libraries/omnia/OmniaReels.kt`): a reel's preview image (an image captioned with its link) shows `OmniaReelOverlay`
  (play button or spinner, "Reel" tag; `messages/impl/omnia/OmniaReelViews.kt`) in `TimelineItemImageView`; a caption that's
  only the reel's link (also the Instagram bridge's "<link> (<link>?igsh=...)") isn't shown (`isOnlyReelLink`, in `showCaption`),
  and the chat list previews such a message as "Reel" (`DefaultRoomLatestEventFormatter`, eventformatter impl).
  Reels the bridge didn't fetch (backfilled: `com.beeper.unresolved_media`, `unresolvedMediaIn`) are fetched when shown or
  tapped (`messages/impl/omnia/OmniaReelResolving.kt`, `LocalOmniaReels`, from `TimelineItemEventRow`; bridge from the sender,
  `omniaReelBridgeOf`): `OmniaBridgeLogins.resolveMedia` calls the bridge's `v3/resolve_media` through omnia-server's
  `provision` service, and the bridge edits the message into the video (its edit mark is hidden in
  `TimelineItemContentFactory`, `com.beeper.dont_render_edited`). A tapped reel opens in the media viewer when its video
  comes (`MessagesView`, `omniaWaitingReel`), else `OmniaReelFailedDialog` (Retry / Open in Instagram); plain reel links
  open in Instagram's or Facebook's app (`openReelOutside`; no WebView: Instagram's pages need a login). Media bubbles take
  the loaded picture's shape when the event's is wrong (`omniaLoadedAspectRatio`, in `TimelineItemImageView`/`VideoView`,
  whose pictures fill their box). Notifications say "<sender> sent you a reel" (`reelNotificationBody`, in
  `DefaultNotifiableEventResolver`).
- Video streaming: `libraries/omnia/OmniaMediaStreaming.kt` (`OmniaMediaStreams`: an `omnia-stream:` URI for a video
  on omnia's server, `<homeserver>/_omnia/media/<server>/<id>`, omnia-server's `media` service, as Synapse ignores Range
  requests; `omniaCtrCipher` decrypts from any block). `MediaViewerDataSource.loadMedia` uses it for videos instead of
  downloading (`omniaDownloaded` downloads for save/share/open, called from `MediaViewerPresenter`);
  Telegram videos come through the same URL, served by omnia-server's `telegram-reactions` (ranges, parallel parts; 2026-11-15);
  `mediaviewer/impl/omnia/OmniaStreamingDataSource` (set in `ExoPlayerFactory`) fetches ranges and decrypts. The video
  player's controls are `mediaviewer/impl/omnia/OmniaVideoControls.kt` (centre play/pause with 10 s skips, seek bar with
  the loaded part, a thin progress line when hidden, speed and landscape buttons, a buffering spinner) and
  `OmniaVideoExtras.kt` (double-tap the sides to skip through the zoomable's `onDoubleClick`, hold for 2× through its
  `onLongClick`, its `gestureModifier` ends the hold), used by `MediaVideoView` (black background, 3 s auto-hide, a
  TextureView player from `res/layout/omnia_video_player_view.xml` so the controls show over the video) instead
  of Element's `MediaPlayerControllerView` (still the audio player's); the viewer's top bar is a dark fade
  (`omniaViewerTopBarBrush` in `MediaViewerTopBar`). Telegram's
  "Too large file" and "... Check Telegram app." notices open the message in Telegram (`messages/impl/omnia/OmniaTooLargeFile.kt`,
  `MessagesState.omniaTelegramLinkOf`, `OmniaTelegramReactions.linkFor`, the service's `/link`), and every Telegram message's
  menu has "Open in Telegram" (`TimelineItemAction.OmniaOpenInTelegram`, opened by `MessagesView`): the Telegram videos
  stored before the bridge streamed its media were deleted from the server (2026-10-28), so that's where they play. WhatsApp polls (text
  from the bridge, "This message is a poll...") open the chat in WhatsApp (`libraries/omnia/OmniaWhatsApp.kt`,
  `messages/impl/omnia/OmniaWhatsAppPoll.kt`, `MessagesState.omniaWhatsAppLinkOf`; `<queries>` in messages impl's manifest).
- Messenger and Instagram calls (owner, 2026-11-06): omnia-server's patched Meta bridges (`docker/meta-bridge`,
  `call-logs.patch`, offered upstream as mautrix/meta#527) send a call as a notice with `fi.mau.meta.call`
  (`libraries/omnia/OmniaCallLogs.kt`: `omniaCallLogIn`), set as `TimelineItemNoticeContent.omniaCall` by
  `TimelineItemContentFactory.omniaCallLog` and drawn as Messenger's card (`messages/impl/omnia/OmniaCallLogs.kt`,
  `OmniaCallLogView`, a branch in `TimelineItemEventContentView`). Tapping it opens the chat in Meta's app to call
  (`openMetaChat` from `MessagesView`: a Messenger DM's `m.me` link, `MessagesState.omniaMessengerLinkOf`, else the
  app): omnia can't place Meta's calls. Calls bridged before the patch stay "Unsupported message".
  Instagram's own call texts the bridge didn't mark ("x started an audio call", "Audio call ended") are read from the
  text (`omniaCallLogFromText`, Instagram and Messenger senders only) and drawn as the same card.
- Network notifications: `libraries/omnia/OmniaNetworkNotifications.kt` (account data
  `<namespace>.network_notifications`, `{"networks": {"<bridge>": "mentions" | "off"}}`), set from a bell on
  each network in the Accounts sheet (`OmniaAccounts.kt`, which also opens the network's Android channel settings) and
  applied by `OmniaNotificationRules.silencedByNetwork` in `omniaArranged` (network from the sender's user ID). The bell's
  icon shows the level (filled all, outlined mentions only, slashed off) and its description names it.
- Notification settings screen (Settings → Notifications, `features/preferences/impl/.../notifications/omnia/`): omnia's own
  in `OmniaSettingsGroup`s instead of Element's. `NotificationSettingsView` has one hook (`OmniaNotificationSettingsContent`
  in place of `NotificationSettingsContentView`, which stays unused; a few of its helpers became `internal`);
  `NotificationSettingsState.omnia` (`OmniaNotificationsState`, from `OmniaNotificationsPresenter`, injected into
  `NotificationSettingsPresenter`). Master switch (system-off warning above it); Networks: a row per network that has
  chats (`OmniaRoomIndex`) or a non-default level, the level on the right, tap for a menu of the levels and "Sound and
  vibration" (`openOmniaNetworkChannelSettings`, `libraries/omnia`); Chats: upstream's one-to-one and group default screens,
  and "Show all activity"; Muted chats: rooms whose mode is mute (with `OmniaMutedUntil`'s end time) with Unmute; Message
  sound (upstream's picker); Troubleshoot and the push provider last. Rows for calls (omnia has none, so the full screen
  intent banner too), `@room` and invitations are hidden and keep their values. `OmniaSettingsRowLayout` is
  `OmniaSettingsRow` with any leading content (the network badge).
- Notification network: `DefaultNotificationCreator.createMessagesListNotification` gives a notification the network's logo
  as its small icon (`OmniaNetwork.notificationIcon`, `ic_omnia_notification_*`: the badge's logo scaled to the size of other apps' status bar icons, about 83% of the slot), the network's colour and its name as the header text (`OmniaNetwork.icon`/`color`/`displayName`),
  from the latest message's sender.
- Conversation notifications: `DefaultRoomGroupMessageCreator` makes the chat's shortcut before posting
  (`push/impl/omnia/OmniaConversationShortcuts.kt`; upstream only made one when you sent from the app), so Android draws
  the notification as a conversation (chat picture with the network's badge, no app logo). A chat with no photo uses the
  latest incoming message's sender's picture (`getRoomBitmap`; the shortcut is re-pushed when it changes). No shortcuts while a PIN is
  set, like upstream. `DefaultNotifiableEventResolver` counts a bridged chat marked direct or named after its sender as a
  DM (the bridge bot makes it 3 members), so the name isn't repeated ("Andy: ..." under "Andy"), with the sender's
  picture when the room has none.
- Reaction notifications: omnia-server's push rule `reaction_to_me` (MSC3664 related event match) pushes reactions to the
  user's messages; `DefaultNotifiableEventResolver.omniaReactionEvent` reads the reaction and the message from the server
  (`libraries/omnia/OmniaReactionNotifications.kt`, as the SDK gives only the message's ID) and posts "Reacted ❤️ to “…”"
  as a message from the reactor (`NotifiableMessageEvent.type` `OMNIA_REACTION_EVENT_TYPE`: opened without focusing the
  reaction). The notification's `OMNIA_LATEST_IS_REACTION` extra keeps `clearReadRoomsNotifications` from removing it,
  as a reaction doesn't make the chat unread.
- Mentions you write are sent with the person's name as their text ("@Ann Lee", `omniaMentionText` in
  `MarkdownTextEditorState.getMessageMarkdown`; the rich text editor's in `MessageComposerPresenter`), not upstream's user
  ID, which chat previews, notifications and other clients showed as "@instagram_123:example.com". The bridges
  turn the link into the network's own mention (Instagram's "@username").
- "(WA)": the WhatsApp bridge names people "Alice (WA)". `OmniaDisplayNames.clean` (`libraries/omnia`) drops it where
  `libraries/matrix/impl` maps names from the SDK (`RoomInfoMapper`, `RoomMemberMapper`, `UserProfileMapper`, the timeline
  profile and `NotificationMapper`), so no screen shows it.
- Notifications (`libraries/push/impl`): `DefaultNotificationDrawerManager.omniaArranged` applies
  `OmniaNotificationRules` (`libraries/omnia/OmniaNotifications.kt`: hidden chats, bridge noise, open merged chat, a
  merged chat notifies under its main room, keeping the message's own room in `NotifiableMessageEvent.omniaRoomId` so a
  quick reply goes there, `KEY_OMNIA_REPLY_ROOM_ID`; the rules are kept for 60 s per session, and the hidden, folders,
  merged chats, network notifications and chat overrides stores call `OmniaNotificationRules.invalidate()` when they change); `NotificationCreator` puts noisy messages from bridge users on a
  per-network channel (`NotificationChannels.getChannelIdForNetwork`, ids `omnia_network_<bridge>`, importance high).
  Messages from bridged people are always noisy (`omniaArranged`): the bridge bot makes even a DM a 3-member room, which
  Matrix's default push rules make "notify without sound" (Android's silent section).
- Reminders: `libraries/omnia/OmniaReminders.kt` (account data `<namespace>.reminders`,
  `{"reminders": {"<room>": {"at", "name"}}}`) hands them to `OmniaReminderScheduler`, implemented in
  `libraries/push/impl/omnia/OmniaReminderAlarms.kt` (AlarmManager + `OmniaReminderReceiver`, registered in push impl's
  manifest; channel `omnia_reminders`). "Remind me" is in `RoomListContextMenu` (times in `libraries/omnia/OmniaQuickTimes.kt`, custom date/time from
  `OmniaDateTimePickerDialog`). Alarms are set again after a reboot by `OmniaReminderBootReceiver` (from the reminders
  kept in SharedPreferences `omnia_reminders`). `RoomListDataSource` sets `RoomListRoomSummary.omniaReminderAt` (clock + time in
  `RoomSummaryRow`) and shows the Reminders view (`OmniaRoomListFilter.remindersOnly`, bottom bar's clock button).
- Snooze (Beeper's; chat menu → Remind me with "Hide Until Then" on): a reminder with `snoozed_at` (`OmniaReminder.isSnooze`, same
  account data `reminders`, also `returned`). `OmniaRoomListArranger` leaves the chat out of every list but Reminders
  until its time (`hidesChat`; a newer message ends it early and removes it), then `OmniaReminders.returnSnoozed` marks
  the room unread and the snooze `returned`, and the chat sorts at the snooze's time (top of the inbox) until read, when
  it's removed (`handleSnooze`; `snoozeChanges` re-arranges when one comes due). The alarm's notification says "Snoozed
  chat is back" (`OmniaReminderAlarms`, a snooze's stored time ends in "s").
- Typing in the chat list: `omnia/OmniaChatListTyping.kt` (home impl) watches the typing notices of the rooms
  `OmniaRoomListArranger.roomsToSubscribe` subscribes to (a `JoinedRoom` each, closed when they scroll away);
  `RoomListState.omniaTyping`, provided as `LocalOmniaChatListTyping` in `HomeView`; `RoomSummaryRow` shows "typing…" (or
  "Ann is typing…" in a group) in the accent colour instead of the preview.
- Delivered and not delivered (Beeper's): `messages/impl/omnia/OmniaDelivery.kt` (`withOmniaDelivery`, run on every
  list by `TimelineItemsFactory`, as items are cached). A bridge bot's read receipt (the bridges' `delivery_receipts`,
  omnia-server's `omnia delivery-status-setup`) marks own messages up to its event's time `Delivered`: the last one shows
  a filled check instead of the outline "sent" one (`TimelineItemReadReceiptView`); a bridge error notice ("⚠️ Your
  message was not bridged", replying to it) marks it `Failed`, a red mark on any own message.
  `TimelineItemReadReceipts.omniaDelivery`, `ReadReceiptViewState.omniaDelivery`.
- People (`OmniaView.People`, sync id `people`, in the Spaces sheet): one entry per person, a unified contact.
  `RoomListRoomSummary.omniaIsPerson` (set by `RoomListRoomSummaryFactory`: a DM or a bridged chat with one person and
  the bot, not a bot's chat); the arranger groups them with `groupedIntoPeople(OmniaContacts.book)` (`omnia/OmniaPeople.kt`)
  using `omniaPeopleGroups` (`libraries/omnia/OmniaPeopleMatching.kt`): the user's contacts first, then shared phone
  numbers (`mergeKeys`' `phone:`), then names only where no two numbered people share them, never across "apart" pairs;
  a network's duplicates with the same number (or none) keep only the newest. Entries are sorted A–Z (`sortOmniaPeople`,
  case/accent-insensitive, `#` last) with letter headers (`omniaPersonLetter`) and an inline quick-filter bar
  (`OmniaPeopleFilterBar`, `filterOmniaPeople`) in `RoomListContentView`. Every entry has `omniaPerson`
  (`OmniaPerson`: chats with their networks, rooms, phone, time; `contactName`); `RoomSummaryRow` shows
  `OmniaPersonChats` (a chip per network's chat) for two or more, and a tap opens the contact card
  (`omnia/OmniaContact.kt` presenter, `RoomListEvent.OmniaContact`, `RoomListState.omniaContact`;
  `omnia/OmniaContactSheet.kt` from `HomeView`): name, number, Message/Rename/Merge, the chats (each opens; ⋮ "Not this
  person") and "Add a chat" (a picker of the other people). Opening a 1-on-1 chat for a person with two or more chats
  shows per-person network tabs under the chat header (`messages/impl/omnia/OmniaNetworkTabs.kt`, `omniaPersonChatTabs`,
  `MessagesState.omniaPersonNetworkTabs`, rendered in `MessagesView`) to switch chats in place. Corrections are synced as
  account data `<namespace>.contacts` (`libraries/omnia/OmniaContacts.kt`, refreshed by `OmniaLiveSync`).
- Send later: `OmniaMessageScheduler` (`libraries/omnia/OmniaSendLater.kt`) implemented with WorkManager in
  `libraries/push/impl/omnia/OmniaSendLaterWork.kt` (list in SharedPreferences `omnia_send_later`, `OmniaSendLaterWorker`
  sends, or replies to `replyTo`, through `OmniaScheduledSend` and waits for the send queue: the local echo's transaction is
  stored once queued (`OmniaScheduledMessage.transactionId`), so a retry only waits for it and never sends twice; it leaves
  the list only when sent, else `Result.retry()` with exponential backoff up to `MAX_SEND_ATTEMPTS`, then the scheduler's
  start-up recovery; cancelling a queued one aborts it in the SDK). Chat screen: "Send later" in `AttachmentsBottomSheet`, dialog and scheduled list
  in `messages/impl/omnia/OmniaSendLater.kt`, hooked into `MessagesState`/`MessagesPresenter`/`MessagesView`. In an
  unencrypted chat the scheduler hands the message to Synapse as a delayed event instead (MSC4140,
  `OmniaScheduledMessage.delayId`, cancelled through `delayed_events/<id>`), so it's sent with the phone off; the SDK can't
  encrypt a message without sending it, so encrypted chats keep WorkManager. The server's held messages are the list
  shared by every device: `refresh` reads `GET .../org.matrix.msc4140/delayed_events` (`parseServerScheduled`,
  `mergeServerScheduled`) when a chat opens and on `OmniaLiveSync`'s timer. Server calls the SDK doesn't wrap go through
  `libraries/omnia/OmniaHomeserverApi.kt`.
- Accounts: `omnia/OmniaAccounts.kt` (home impl), a sheet opened from a link button in `HomeTopBar`
  (`onOmniaAccountsClick`), listing each network with its chat count; "Log in" opens the bridge bot's DM (creating it)
  and sends `login`. Google Messages' "Log in" instead signs in to Google in a WebView (`omnia/OmniaGoogleSignIn.kt`),
  then sends `login google` and the account's cookies to `@gmessagesbot`. Wired through `RoomListState.omniaAccountsState`
  and `HomeView`. "Log in" opens omnia's login window (`omnia/OmniaNetworkLogin*.kt`, `OmniaLoginWebViews.kt`) when
  `OmniaBridgeLogins.available()` (`libraries/omnia/OmniaBridgeLogin.kt`) lists the bridge: the bridges' provisioning
  API through omnia-server's `provision` service (`<homeserver>/_omnia/provision/<bridge>/...`, the session's token):
  flows (preferred order in `orderedLoginFlows`), forms, QR/code/emoji waits (`libraries/qrcode`), cookie logins in a
  WebView (`OmniaLoginCookies.kt`), Discord's token (`v1/login/token`). Otherwise it falls back to the bot chat.
  Messenger (owner, 2026-11-06: Facebook locked the account after each password login): its Messenger Lite password
  flows are never offered (`hiddenFlows`), Log in starts the `facebook` flow at once (`directFlows`), and when the server
  runs omnia-server's `login-browser` service (`loginBrowserBridges`, `OmniaBridgeLogins.loginBrowserAvailable`) its
  cookies step (also Instagram's and LinkedIn's cookie flows, since 2026-11-10) is signed in on a Chromium on the server, not a WebView on the phone: `OmniaLoginBrowserStep` opens it at
  the view's pixel size (`openLoginBrowser`), shows its bare noVNC page (`OmniaLoginBrowserView`; while a text field
  there has focus the page calls `omniaBrowser.keyboard(show, kind)` and an invisible native `LoginBrowserField` takes the
  keyboard, with autofill hints, sending its changes to the page's `omniaSend`), long-polls `awaitLoginBrowser` for the cookies and
  submits them like the WebView's (fields from request headers too, LinkedIn's: the app sends each field's `pattern` and
  source's `request_url_regex`). Closing the window closes the server's session.
  Discord's "Log in on Discord" uses it too when the service lists `discord` (2026-12-31: Discord ends a login made on the
  phone once the bridge uses it): `discordBrowserStep` is empty as the server knows the page, and its `token` value goes
  to `discordToken`. The phone's WebView (`OmniaDiscordWebView`) is only for servers without it;
  a server that couldn't be asked shows an error, as Discord would end the phone's login anyway.
  "Manage" on a connected network the server lists is a menu (bot chat, Log out: `OmniaBridgeLogins.logOut`, every
  login from `v3/whoami` through `v3/logout`; `OmniaAccountsEvent.LogOut`/`ConfirmLogOut`). A network whose bridge state
  has one of `OmniaServiceStatus.PHONE_NEEDED_ERRORS` (`wa-phone-offline`...) is `OmniaLinkState.PhoneNeeded` (amber,
  banner).
- Translation (Telegram-style): `libraries/omnia/OmniaTranslation.kt` (`OmniaTranslations`, implemented by
  `OmniaTranslator`: Telegram's free translation first (`<homeserver>/_omnia/telegram-reactions/translate`, omnia-server's
  `telegram-reactions`, with the session's access token from `SessionStore`; paused for its 429's `retry_after`), then
  Gemini (`gemini-3.5-flash-lite`, Google AI Studio's free tier) when a key is set (encrypted at rest via Android Keystore AES-256-GCM in `OmniaSecretPreference`, transparently migrating any legacy plaintext key on first read), falling back to Google ML Kit on the
  phone with no key, while Gemini's limits are reached (429) or after any Gemini error; cache in memory;
  settings in SharedPreferences `omnia_translation`; translations also kept on disk by `OmniaTranslationDiskCache` (off-main-thread IO),
  `noBackupFilesDir/omnia_translations.jsonl`, keyed by a hash so originals aren't stored). Captions are translated too
  (`omniaTranslatableText`, shown in `TimelineItemEventContentView.CaptionView`), also in the media viewer
  (`mediaviewer/impl/omnia/OmniaCaptionTranslation.kt`, from `MediaViewerPresenter`).
  Chat screen: `messages/impl/omnia/OmniaTranslation.kt` (bar + presenter; the bar, always a floating card like Telegram's,
  only shows while the chat is translated, turned on from "Translate chat" in the chat's ⋮ menu, `omnia/OmniaChatMenu.kt`, or
  offered when the chat's messages are in another language; its gear opens a menu with "Translate my messages into …" and
  the Gemini key; closing it stops the offer for that chat,
  `OmniaTranslations.dismissOffer`, SharedPreferences `omnia_translation`), hooked into
  `MessagesState`/`MessagesPresenter`/`MessagesView`; `TimelineItemTextView` shows the translation from `LocalOmniaTranslations` marked "✨ Translated" (`OmniaTranslatedText`; the original's links stay tappable: inline where the translation keeps their URL or label, else listed under it, `omniaLinkedTranslation`), or the text pulsing with "✨ Translating…" while it's pending (`OmniaTranslatingText`,
  which tells the presenter it's on screen, `OmniaTimelineTranslation.onShown`, so it's translated first; two batches at once).
  One message: "Translate"/"Show original" in its long-press menu (`TimelineItemAction.OmniaTranslate`/`OmniaShowOriginal`,
  offered by `ActionListPresenter`, handled in `MessagesPresenter`; `OmniaTranslations.translatedMessages`).
  Outgoing translation: `JoinedRoomLoadedFlowNode` wraps the room with `omniaTranslatingRoom` (`OmniaTranslatingTimeline`
  translates `sendMessage`/`replyMessage` when `outgoingLanguage(room)` is set; use `Timeline.asMergedTimeline()` to see
  through it). Chat-list previews of translated chats: `RoomListDataSource.withTranslatedPreview`.
  A translated chat's Telegram buttons are translated too (`omniaButtonTexts`, passed to `presentOmniaTranslation`, after
  the messages; left out of the bar's counts; a reply keyboard's button still sends its own text).
  R8 keep rules for ML Kit are in `app/proguard/common/omnia-mlkit.keep`.
  ML Kit's licence URL is allowed in `app/build.gradle.kts` (licensee) and `com.google.mlkit` in `settings.gradle.kts`'s
  Google repository filter.
- NSFW mode: `libraries/omnia/OmniaNsfwMode.kt` toggles Element's media preview setting (`MediaPreviewValue.Off`/`On`,
  synced account data). Toggled from the top bar's profile menu (`OmniaProfileMenu`, `OmniaHomeMenu.nsfwMode`, `RoomListEvent.OmniaToggleNsfwMode`)
  and `OmniaChatMenu` (`TimelineProtectionEvent.OmniaToggleNsfwMode`); `TimelineProtectionState.omniaNsfwMode` also hides
  your own media.
- Top messages: `messages/impl/omnia/OmniaTopMessages.kt` ("Top messages" in the chat's ⋮ menu (`OmniaChatMenu`) opens a full-screen
  list of the period's messages with the most reactions; it paginates the live timeline back to the period's start).
  Hooked into `MessagesState`/`MessagesPresenter`/`MessagesView` (button in `menuActions`, tap focuses the event).
  Telegram chats use Telegram's own counts (`libraries/omnia/OmniaTelegramReactions.kt`, from
  `<homeserver>/_omnia/telegram-reactions`, omnia-server's `telegram-reactions` service; `withTelegramCounts`), as the
  bridge drops channel reactions; no history is loaded when every room of the chat is a Telegram chat. "Open in
  Telegram" opens each Telegram message in Telegram's app (the server's `tg://` link).
- Unread count: the bottom bar's number is `RoomListDataSource.omniaUnreadCount` (unread notifications, hidden chats
  left out), passed as `RoomListState.omniaUnreadCount` and used by `HomePresenter` instead of the SDK's total.
  "Mark as read" is always in `RoomListContextMenu`; folders have it too (`OmniaFoldersEvent.MarkAsRead`, handled by
  `RoomListPresenter` wrapping the folders' event sink). The "Rooms" filter is labelled "Groups"
  (`RoomListFilter`, `RoomListFiltersEmptyStateResources`, Omnia strings).
- Network status: the server's status service writes account data `<namespace>.status` (omnia-server
  `scripts/omnia-status.py`); `libraries/omnia/OmniaServiceStatus.kt` reads it. The Accounts sheet shows a status dot and
  text per network and a Server row; `omnia/OmniaStatusBanner.kt` shows a banner above the chat list
  (`RoomListContentState.Rooms.omniaStatusAlert`, set in `RoomListPresenter`) for a network that needs attention. The
  server also messages the user in the bridge bot's chat; bridge bots are exempt from per-network silencing.
  The server also publishes each network's last incoming message (`last_message`) and marks a connected network that has
  gone unusually quiet (`quiet_since`, `OmniaLinkState.Quiet`: amber dot and banner). `OmniaServerStatus.overall()` gives
  `OmniaHealth`, which `RoomListPresenter.omniaHealth` (Problem too while `SyncState.Offline`) passes as
  `RoomListState.omniaHealth` to the top bar's `OmniaHealthButton` (`OmniaHomeMenu.health`), which opens Accounts.
- Delivery check (owner, 2026-11-09: Messenger's bridge said connected but delivered nothing until restarted):
  `libraries/omnia/OmniaDeliveryCheck.kt` (the networks' apps by package, `incomingMessageTime` from a notification's
  MessagingStyle, `report`) and `push/impl/omnia/OmniaDeliveryWatcher` (a NotificationListenerService in push impl's
  manifest, running once the user grants notification access from Settings → App settings, `OmniaDeliveryCheckItem`)
  POST each new incoming message's network and time, nothing else, to `<homeserver>/_omnia/provision/watchdog`;
  omnia-server's status service restarts a bridge that hasn't brought it within 4 minutes and says so in the bot's chat.
- Call relay (owner, 2026-11-19: calls to the personal phone's SIM shown on the work phone): `libraries/omnia/OmniaRelay.kt`
  (`OmniaRelay`: omnia-server's `provision` relay, `POST`/`GET /_omnia/provision/relay`, which pushes only an ID to every
  pusher as event `$<id>:<server>` in the made-up room `!omniarelay:<server>`; `OmniaCallRelay`, the setting and its
  permissions, Settings → App settings → "Calls on my other devices", `OmniaCallRelayItem`). The phone with the SIM:
  `push/impl/omnia/OmniaCallRelay.kt`'s `OmniaPhoneStateReceiver` (manifest PHONE_STATE, works with omnia closed;
  READ_PHONE_STATE, READ_CALL_LOG for the number, READ_CONTACTS for the name) sends ringing, then answered/missed/ended.
  Each item names the phone (`OmniaRelay.phoneName`: Android's Device name, e.g. "My Pixel", else the model; the Matrix
  device's name is upstream's "Element X Android", which `deviceNameOf` ignores). When a call ends, its call log entry
  gives the calling app (`PHONE_ACCOUNT_COMPONENT_NAME`, e.g. Teams, which uses the phone's calling) and the caller's
  name, sent as `app`/`name` ("Missed Teams call from Jane"; no Call back for an app's call).
  Apps that run their calls themselves (Messenger, WhatsApp, Signal...; owner, 2026-11-20: no call history needed) are
  seen through their call notifications (`push/impl/omnia/OmniaAppCalls.kt`, fed by `OmniaDeliveryWatcher`, so it needs
  notification access, asked for when the relay is turned on): call style or full-screen call notifications ring, an
  ongoing one answers, the ringing one going away (or the app's missed-call notification) is missed; caller from the call
  style's person or the title. Skipped while the phone's own call state has a call, so nothing is sent twice.
  Receiving: `DefaultPushHandler` hands relay pushes to `OmniaRelayPushes` (`DefaultOmniaRelayPushes`: fetches the item,
  skips this device's own, shows "Mum is calling"/"Missed call from Mum" with Call back, channel `omnia_relayed_calls`).
  Formats in omnia-server's `docs/ACCOUNT_DATA.md` ("Device relay").
- Clipboard Sync (`libraries/omnia/OmniaRelay.kt`'s `OmniaClipboardRelay`; `push/impl/omnia/OmniaClipboardService.kt`): the
  newest clip that couldn't be sent waits in memory (`OmniaPendingClip`, 20 minutes, dropped by a newer copy or received
  item) and `OmniaClipboardRelay.recover` sends it wherever the server is found to answer again (the service's health checks
  and retries, the watchdog and recovery workers, the alert's Retry). `readClip` tells a clip over a limit
  (`OmniaClipboardRead.TooLarge`) from an empty one. A copy made in the capture cooldown is captured when it ends
  (`clipboardCaptureDelay`).
- RCS or SMS: a Google Messages chat's feature set id ends in `.rcs` or `.sms` (`OmniaChatFeatures.textingProtocol`), and
  the composer's hint says "RCS message" or "Text message" like Google Messages (`messages/impl/omnia/OmniaTextingProtocol.kt`,
  passed as `MessageComposerView`/`TextComposer`'s `omniaPlaceholder`; `MarkdownTextInput` updates the hint when it changes).
- Capability-aware composer: `libraries/omnia/OmniaChatFeatures.kt` reads account data
  `<namespace>.room_features` (copied from the bridges' `com.beeper.room_features` by the server's status
  service, as Element's sync doesn't fetch it; `OmniaChatFeaturesProvider`, `messageRoomId` for merged chats).
  `ActionListPresenter` drops edit/remove/reply/thread/end-poll the message's network can't do (and edit/unsend past its
  time limit) and limits reactions (`ActionListState.Target.Success.omniaOnlyListedReactions` hides the picker);
  `MessagesPresenter` sets `MessagesState.omniaChatFeatures` for the Send via room, which hides poll/location in
  `AttachmentsBottomSheet` and shows `OmniaTextLengthWarning` (`messages/impl/omnia`) past `maxTextLength`. `AttachmentsPreviewPresenter`
  checks the files against the network's `file` features (`OmniaChatFeatures.fileProblem`, mautrix's MIME matching;
  `messages/impl/omnia/OmniaAttachmentCheck.kt`) and `AttachmentsPreviewView` shows `OmniaFileProblemDialog`. A file's caption is always sent as its own text message after the file, by `OmniaTranslatingTimeline` (the
  room wrapper from `JoinedRoomLoadedFlowNode`, also wrapping threaded timelines), as the owner asked (some networks, like Instagram, drop captions); multi-media galleries (`sendGallery`) are also sent as individual media messages in order (followed by any caption) instead of `dm.filament.gallery`, which mautrix bridges reject.
- Reactions in a message's menu: `messages/impl/omnia/OmniaReactions.kt`. `OmniaReactionsRow` (a pill, evenly spaced, "+"
  beside it) replaces upstream's `EmojiReactionsRow` in `ActionListView`; it shows the user's favourites
  (`libraries/omnia/OmniaReactionFavourites.kt`, account data `<namespace>.reactions`, `{"favourites": [...]}`,
  read by `ActionListPresenter` into `ActionListState.Target.Success.omniaFavourites`), edited in place by holding a
  reaction (`OmniaFavouriteReactionsEditor`, `ActionListEvent.OmniaSetFavouriteReactions`; new ones are typed from the
  keyboard, `omniaEmojisIn`; held and dragged to reorder, `omniaMoved`). "+" is still Element's picker.
- Emojis everywhere are drawn in Gboard's design (Noto Color Emoji): `OmniaEmoji` (designsystem `theme/OmniaEmoji.kt`,
  called from `ElementXApplication`) sets up EmojiCompat with `setReplaceAll(true)`; the androidx startup
  `EmojiCompatInitializer` is removed in the app's manifest.
- Live sync: `omnia/OmniaLiveSync` (home impl, created by `RoomListPresenter`) re-reads omnia's account data stores when
  the server pokes: custom account data can't be observed through the SDK, so omnia-server's status service sends the
  user's devices a to-device `<namespace>.account_data` (`{"type": "<changed type>"}`, sender the user), received
  through `MatrixClient.customToDeviceMessages` (new, `RustMatrixClient`: the SDK's `subscribeToCustomToDeviceMessages`;
  `todevice/CustomToDeviceMessage` in matrix api). The poke comes through the encryption sync, which can beat the sync
  bringing the account data, so the store is re-read at 0, 2 and 5 s. It also re-reads everything every 30 s until the
  first poke, then every 5 min, while the app is on screen (sync stops in the background, so it pauses there,
  `AppForegroundStateService`, and refreshes 3 s after coming back); each store skips a refresh for `WRITE_SETTLE_MS`
  after changing its own data. Pulling down on the chat list (`omnia/OmniaPullToRefresh.kt`, wrapping `RoomsView` in
  `RoomListContentView`; `RoomListEvent.OmniaRefresh`, `RoomListState.omniaRefreshing`) calls `OmniaLiveSync.forceSync`:
  restarts the sync, waits up to 10 s for it to run, then re-reads every store.
- No end-to-end encryption for new rooms (owner, 2026-10-30): `DefaultSessionEnterpriseService.isEncryptionDisabledByHomeserver`
  is true, so new DMs and rooms are unencrypted (upstream's own switch); the bridges' `encryption.default` is off on the
  server. Existing encrypted rooms stay encrypted. The composer's "Not encrypted" notice is hidden (`OMNIA_HIDES_NOT_ENCRYPTED`
  in textcomposer's `TextComposer.kt`); chat info still shows the badge.
- Settings (`PreferencesRootView`): omnia's App settings section comes first (Notifications, moved from
  `PreferencesAccountView` with `omniaShowNotifications = false`; Appearance; Colours and chat style; Translation, the
  Gemini key, `PreferencesRootEvent.OmniaSetGeminiKey`, in `OmniaGeminiKeyDialog`, whose Test key button tries a key with one
  translation, `OmniaTranslations.checkGeminiKey`, and explains Google's error; Ad blocking; media, screen lock, location), then Element's
  account section. Bridged chats show no call buttons that can't be used (`MessagesMenuActions`, `hasPermissionToJoin`).
  Chat previews leave out the sender while a bridged sender's name hasn't loaded (`DefaultRoomLatestEventFormatter`,
  `isOmniaUnnamedGhost`) and in a bridged DM that still holds the bridge bot (`RoomListRoomSummaryFactory.hasOnlyTwoMembers`), and `OmniaRoomListArranger.arrange` drops rooms the SDK's list holds twice.
- Deleted messages (`libraries/omnia/OmniaKeptMessages.kt`): others' messages are kept on the phone (SQLite
  `noBackupFilesDir/omnia_kept_messages.db`, 30 days) when `DefaultNotifiableEventResolver` resolves their notification
  or `TimelineItemContentFactory` shows them; a redacted one is drawn from its copy (`TimelineItem.Event.omniaDeleted`,
  set in `TimelineItemEventFactory`): dimmed bubble, "Deleted" by the time (`TimelineEventTimestampView`, never hidden
  by `omniaHidesTime`), menu limited to copy/view source (`ActionListPresenter.omniaForDeleted`), no reactions.
  Media of messages up to 7 days old (photos, video thumbnails, videos up to 10 MB) is downloaded as the server stores it
  (still encrypted, from omnia-server's `media` service) into `cacheDir/omnia_kept_media` (`OmniaKeptMedia`, 500 MB cap);
  `RustMediaLoader` reads it before downloading, and saves the SDK's download (re-encrypted, `OmniaKeptMedia.save`) of
  media `want`ed by a kept message, which is fetched 15 s later if nothing loaded it. `OmniaServerMediaStreams` doesn't stream a kept
  video, so the viewer's download plays it from the phone. The notification resolver skips hidden chats and
  Telegram groups and channels. A deleted message the phone has no copy of is read back from the server
  (`OmniaServerDeletedMessages`: Synapse keeps deleted content and MSC2815's `include_unredacted_content` lets the admin
  read it; unencrypted chats only), asked for by `TimelinePresenter.omniaRequestDeleted`; `TimelineItemsFactory.replaceWith`
  rebuilds the items shown as deleted when one arrives (`omniaDeletedChanges`). Parsed by `OmniaMatrixContent`.
  One toggle in the chat's ⋮ menu (`OmniaChatMenu`) shows deleted messages and hidden ones (bridge noise, ads) together,
  for every chat; off by default (deleted ones then show as "Message removed"): `libraries/omnia/OmniaMessageVisibility.kt` (SharedPreferences `omnia`, loaded in `ElementXApplication`), read by
  `TimelineItemContentFactory.omniaKeptOrDeleted` and `OmniaTimelineInputs`/`MergedTimeline` (`arrangedForOmnia(showHidden)`).
- Note to self: `libraries/omnia/OmniaNoteToSelf.kt` makes a room (unencrypted since 2026-10-30) with only the user ("Note to self") once,
  stored in account data `<namespace>.note_to_self` (`{"room": "<room id>", "set_up": true}`); called by `OmniaLiveSync`
  after its first wait, so a new device has synced the account data first. Once synced, it's pinned and given a drawn
  bookmark avatar once (`set_up`).
- `app/build.gradle.kts`: debug builds made by CI are named `omnia .<run number>` (`GITHUB_RUN_NUMBER`), matching their
  release; `omnia.optimizedDebug` property, `omniaRelease` signing config and release lint off (see
  Building). The version code is Element's `YYMMRR` then two digits for `omnia.releaseNumber` (the N of a `v*-omnia.N`
  tag, passed by `omnia-release.yml`; 0 otherwise), then the ABI digit; the version name gets `-omnia.N`.
- Crash details: after a crash `CrashDetectionView` (rageshake api) shows the stack trace with Report (the bug report
  screen, to omnia's server) and Copy buttons (`CrashDetectionState.crashInfo`, set in `DefaultCrashDetectionPresenter`).
- `DefaultAppPreferencesStore.defaultLogLevel`: debug builds log at INFO, not TRACE (TRACE slowed the app).
- No analytics (owner, 2026-11-15): `plugins/.../ModulesConfig.kt` gives omnia's (non-enterprise) build
  `AnalyticsConfig.Disabled`, so `services:analytics:noop` is built in instead of PostHog and Sentry (Element's); there's no
  Settings → Analytics row and no consent screen.
- No "Delete account" in Settings (`OMNIA_HIDES_DELETE_ACCOUNT`, `PreferencesAccountView`): on omnia's single-user server
  it would delete the account and every bridge login with it.
- "Report content" isn't offered for bridged people's or bridge bots' messages (`ActionListPresenter`): it reports to
  omnia's own server. Profile changes are bridge noise for everyone (`isBridgeHousekeeping`): your own Matrix name or
  picture never reaches the networks. `DefaultIndicatorService.showRoomListTopBarIndicator` leaves out the recovery
  key/backup nag (no red dot on the user's picture; Settings' Encryption row keeps it).
- Settings has one Appearance row (summary "<mode> · colours, theme and chat style") opening `OmniaAppearanceDialog`, which
  takes Element's light/dark/system choices as `modeOptions` (`OmniaModeOption`) at its top. The Spaces sheet is titled
  "More" and has "Lists" and "Networks" headings.
- Swipe actions on chat rows (`omnia/OmniaSwipeableRoomRow.kt`, wrapping `RoomSummaryRow` in `RoomListContentView` in a
  Material3 `SwipeToDismissBox`; designsystem's swipe only goes one way): right = read/unread, left = archive or unarchive.
  The action runs once the row settles (`confirmValueChange` runs several times per swipe); folders, invites, knocks and the
  pinned circles don't swipe (`omniaCanSwipe`); TalkBack gets both as custom actions.
- Multi-select on the chat list (`omnia/OmniaChatSelectionPresenter.kt` state/events/presenter, `OmniaChatSelectionView.kt`
  top bar and checkmark): "Select" is the chat menu's first item (`RoomListEvent.OmniaSelectChat`); then a tap or long press
  on a row (`RoomSummaryRow.omniaSelecting`/`omniaSelected`, highlighted with a check over the avatar) or a pinned circle
  toggles it, the top bar is `OmniaChatSelectionTopBar` (X, "N selected", read/unread, pin, archive and a menu with mute
  always/unmute, move to folder, low priority, hide), back exits (`HomeView`), swipes are off (`OmniaSwipeableRoomRow.swipeEnabled`)
  and the bottom bar isn't shown. `RoomListPresenter` calls `OmniaChatSelectionPresenter.present(summaries, hiddenRooms,
  dispatch = ::handleEvent)` and each action sends the single-chat `RoomListEvent` (`MarkAsRead`, `SetRoomIsFavorite`,
  `MuteChat(Always)`, `SetRoomIsArchived`, `SetChatHidden`, `SetRoomIsLowPriority`) once per chat, so merged chats and the
  stores behave as from the chat menu; the toggles act on all selected (read when at least half are unread, pin/mute/archive/
  hide/low priority unless every chat already has it). Move to folder is `RoomListEvent.OmniaMoveToFolder`, which opens the
  folder picker for all of them (`OmniaFoldersState.Chat.more`). Folders, invites and knocks can't be selected.
  `RoomListState.omniaSelection`, passed to `RoomListContentView.omniaSelection`.
- Multi-select in a chat (`messages/impl/omnia/OmniaMessageSelection.kt`): "Select" (`TimelineItemAction.OmniaSelect`, in
  `ActionListPresenter` beside the other omnia actions, handled in `MessagesPresenter`) enters upstream's timeline selection mode
  with a new `SelectionAction.Select` (any sent message that isn't a state change, removed message or call notice; works without
  the `MessageMultiSelect` flag, which upstream removed in the 2026-11-16 merge). `MessagesState.omniaMessageSelection`
  (`presentOmniaMessageSelection`) replaces `SelectionModeTopBar` with `OmniaMessageSelectionTopBar`: Copy (texts or captions,
  oldest first, "Sender: text" when several senders, then leaves selection mode), Forward (upstream's `navigator.forwardEvents`,
  only when every message can be forwarded) and Delete (only when every message can be removed by `omniaCanRemove`, which is
  `ActionListPresenter`'s own redact rules: permissions, content filters, omnia's deleted copies and `OmniaChatFeatures.canDelete`
  of each message's own room; confirmed in `OmniaDeleteMessagesDialog`, then `redactEvent` per message through the timeline
  controller, so `MergedTimeline` routes each to its room). Upstream's Forward entry (`SelectionAction.Forward`) is unchanged.
- Mute from the chat list: Mute (1 hour, 8 hours, 1 week, Always) / Unmute ("Muted until 18:30") in `RoomListContextMenu`
  (`RoomListEvent.MuteChat`/`UnmuteChat`). `libraries/omnia/OmniaMutedUntil.kt` mutes every room of a merged chat with
  `NotificationSettingsService.muteRoom` and keeps timed ends in account data `<namespace>.muted_until`
  (`{"rooms": {"<room>": <ms>}}`; Always isn't listed); `expireDue` (from `OmniaLiveSync`) and
  `push/impl/omnia/OmniaMuteAlarms.kt` (an inexact AlarmManager alarm per room, re-set after a reboot, SharedPreferences
  `omnia_mutes`) restore the default mode with the app closed. Folder mutes and chat mutes don't know about each other.
- Chat menu (`RoomListContextMenu`, its parts in `omnia/OmniaChatMenuParts.kt`): tiles for read or unread (only the one that
  applies), Pin, Mute (its durations open under the tiles) and Archive (`OmniaMenuTiles`); Select, Remind me (`OmniaRemindMe`:
  one list of times, a snooze when "Hide Until Then" is on), Low priority, Folder, Hide, Customise (opens Rename, Change
  photo and Merge), Settings; Report (hidden for bridged chats) and Leave.
- Two panes (`appnav/OmniaTwoPane.kt`, from `LoggedInFlowNode`): from 720 x 480 dp (tablets, open foldables) the chat list
  stays at the left and what's opened from it (a chat, Settings) is beside it, "Pick a chat" while nothing is. The back stack
  is a phone's: `OmniaPanesOnScreenResolver` keeps the elements under the top on screen, and the transition handler puts
  Home left and the rest right. The activity isn't recreated when the window changes, so `OmniaPanesChanged` has the back
  stack ask the resolver again. A chat opened from the list takes the open one's place (`clearBackstack`), and its row is
  marked (`LocalOmniaOpenChat`, `libraries/omnia`). A photo or video opens over both panes (`OmniaTakesFullWindow` in
  `MediaViewerNode`; `OmniaFullWindow.kt` in `libraries/architecture`): the right pane becomes as wide as the window (`omniaRightPane`, read at layout, as Appyx keeps a
  screen's modifier), and
  `OmniaOverlayBox` (used by `BackstackWithOverlayBox` and `MessagesFlowNode`) keeps the chat under it in its place. With a physical keyboard or TalkBack the viewer is a screen of its own, not in
  the overlay (`canUseOverlay`), and gives the window back when it starts to leave.
- Default colours shared with the desktop app: `libraries/omnia/src/test/resources/omnia-tokens.json` is the same file as
  omnia-windows' `ui/src/theme/omnia-tokens.json`; `OmniaTokensTest` and its `tokens.test.ts` check each app against it.
  Change a colour in both apps and both copies.
- Empty lists (Archive, Reminders, Send later, Requests, Low priority, Hidden, Codes, an open folder) say how chats get there
  (`omnia/OmniaEmptyLists.kt`, from `RoomsView` in `RoomListContentView`, given `omniaView` by `HomeView`).
- New chat on a network (`features/startchat/impl/.../omnia/`, `libraries/omnia/OmniaNewChat.kt`): "New chat on a
  network" is the first row of Start chat (`StartChatView.onOmniaNewChatClick`, passed by `StartChatNode` only when
  `OmniaBridgeLogins.available()` has a bridge besides Discord, whose older bridge has no `v3`; `StartChatNavigator.onOmniaNewChat`,
  `NavTarget.OmniaNewChat` in `StartChatFlowNode`). `OmniaNewChatPresenter`/`View` list the networks the user is logged in
  to (`omniaNewChatNetworks`; one is chosen at once), then a field (phone keyboard for WhatsApp, Signal and Google Messages,
  `identifierKind`) that filters the bridge's contacts and searches after a 350 ms pause, with a "Message <typed>" row.
  `OmniaBridgeLogins.resolveIdentifier`/`createDm`/`searchUsers`/`contacts` (bridgev2's `v3/resolve_identifier`,
  `create_dm`, `search_users`, `contacts`, allowed by omnia-server's `provision` service since 2026-11-15; parsed into
  `OmniaBridgeContact`) do the work; `createDm`'s `dm_room_mxid` is opened through `navigator.onRoomCreated`, errors are
  worded by `omniaNewChatError`.
- Chat info (`features/roomdetails/impl`, `omnia/` package; `libraries/omnia/OmniaChatInfo.kt`): `RoomDetailsView` shows
  omnia's header (`OmniaChatHeader`: the chat's own name and photo, as the room is wrapped by `omniaOverriddenRoom`; a
  `NetworkBadge` per network, a merged chat lists each; a WhatsApp DM's phone number), an actions row (Mute, Search through
  `RoomDetailsNode.Callback.navigateToChatSearch`, "Open in <app>" with `openOmniaChatInApp`: a `wa.me`/`m.me` link, else the
  app; `<queries>` in the module's manifest) and an omnia section (Hide/Unhide, Rename in omnia only), presented by
  `OmniaDetailsPresenter` (`RoomDetailsState.omnia`). The "Not encrypted" badge is hidden, favourites are "Pin", bridge
  bots are left out of the people count and member list (`OmniaChatInfo.peopleCount`, `withoutBridgeBots`, also in
  `RoomMemberListPresenter`), Invite, Share, calls and Report room are hidden for bridged chats, and leaving one asks first,
  saying it only leaves omnia (`OmniaLeaveConfirmation`).
- Chat search (`messages/impl/omnia/OmniaChatSearch.kt`): "Search" in the chat's ⋮ menu (`OmniaChatMenu`) and chat info's
  Search button open a full-screen dialog (`OmniaChatSearchDialog`, from `MessagesView`; `presentOmniaChatSearch`,
  `MessagesState.omniaChatSearch`, 300 ms debounce): results newest first with the query highlighted
  (`omniaHighlightedSearchBody`, moved to `libraries/omnia/OmniaSearchHighlight.kt`; global search uses it too), bridge noise
  left out; a tap focuses the message (`TimelineEvent.FocusOnEvent`; a merged chat finds its room). The search is
  `omniaChatMessageSearch` (`libraries/omnia/OmniaChatSearch.kt`): per room of the chat the SDK's index (empty
  `OmniaNoLocalMessageSearch` when `isMessageSearchAvailable` is false) combined with `withOmniaServerSearch`, a merged
  chat's rooms joined by `OmniaMultiRoomMessageSearch`; it pages itself while under 12 results, as the SDK filters by room
  after ranking. Other screens open it with `OmniaChatSearchLauncher.request(roomId)` (`libraries/omnia`, session-scoped;
  consumed by that room's `OmniaMessagesPresenter`): chat info's `RoomDetailsFlowNode.navigateToChatSearch` requests it and
  goes back to the chat.
- Performance (found by profiling on the emulator; debug builds are `profileable`, `app/src/debug/AndroidManifest.xml`, so
  simpleperf/Perfetto work on CI's APK too): `GlobalSearchPresenter` doesn't send the SDK the empty message search it
  starts with; `RustMatrixClient.ignoredUsersFlow` and `RustHomeserverCapabilitiesProvider` run on the session
  dispatcher (the SDK polls a call's future, TLS handshake included, on the calling thread, and presenters call from
  the main thread); `omniaMessageShieldProvider` works each shield out once. (Omnia's `libraries/rustls-tls`, which read the TLS
  verifier's trust anchors once per run, was dropped in the 2026-10-31 merge: upstream's own copy of `CertificateVerifier`
  skips the revocation check that cost them.)
  `RoomListDataSource` takes only the newest SDK list, at most one every 200 ms (`SDK_UPDATE_SPACING_MS`), as each
  update re-arranges every room; `arrangedForOmnia` (which always rebuilds its dividers, as the SDK's carry no time) sorts only when something is out of order and remembers
  each item's bridge-noise result (`OmniaNoiseCache`); streamed videos are kept, still encrypted, in
  `mediaviewer/impl/omnia/OmniaVideoCache` (300 MB LRU in the cache folder), used by `OmniaStreamingDataSource`.
  `RoomListDataSource.subscribeToVisibleRoomsIfNeeded` also subscribes to merged chats' other rooms and the pinned chats.
  Chat opening (`RustRoomFactory`, `OmniaWarmTimelineCache`, `OmniaChatListTyping`): `OmniaChatListTyping` observes typing
  directly via `MatrixClient.observeRoomTypingMembers` / `getRoomMemberDisplayName` instead of opening full `JoinedRoom`s;
  `RustRoomFactory` opens different rooms concurrently on `io` instead of behind a global single-threaded mutex and keeps a
  bounded warm LRU pool (`OmniaWarmTimelineCache`: 8 rooms, 5 min TTL, evicted on leave/destroy) of live Rust `Timeline`s
  from rooms opened as chats (`subscribeToSync()`), so reopening a recent chat skips rebuilding its timeline from SQLite;
  `OmniaMergedRoom` loads secondary rooms concurrently; `EventTimelineItemMapper` caches `debugInfo()` per mapped item;
  `omniaMessageShieldProvider` short-circuits bridge ghost senders before reading `debugInfo()`; and `OmniaLinkPreviewViews`
  / `OmniaReelResolving` read `event.debugInfo` off the main thread.
  Baseline profile: `app/src/main/baseline-prof.txt` (new file; AGP compiles it into `assets/dexopt/baseline.prof` and the
  `profileinstaller` already in the app installs it, so startup and first scrolls are fast right after an update). Made
  on 2026-10-29 by hand, not with the baselineprofile plugin: a local, unobfuscated `assembleGplayDebug` x86_64 APK on
  an AVD, signed in, used (cold starts, chat list scrolls, chats opened and scrolled back), then `adb shell pm
  dump-profiles --dump-classes-and-methods com.orvos.omnia.debug` and `/data/misc/profman/<package>-primary.prof.txt`
  pulled, `[` lines dropped and `LC_ALL=C sort -u`. Redo it after big changes.
- Emulator tests (`tools/omnia/e2e`, README there): Maestro
  flows plus Python against a throwaway local Synapse (`omnia.test`, fake bridge users through an appservice) on the
  `omnia-e2e` AVD with its own adb server (5047). The test build (`-Pomnia.e2eHomeserver="<server name> <URL>"`, app
  `resValue`s) signs in there instead (`libraries/omnia/OmniaServer.kt`, used by `DefaultEnterpriseService`) and enables
  `push/impl/omnia/OmniaE2ePushReceiver` (`@bool/omnia_e2e`, shell-only), the tests' stand-in for Firebase. `bench.py` there measures the app's CPU time
  at a cold start with many chats (the room window's benchmark). Add a
  scenario when changing the chat list order, merged chats, notifications, send later or deleted messages.
- Tests: `scrollToAndClickOn` (testutils) for items below the fold of Omnia's longer chat menu and Settings' Add account; two banner tests in
  `RoomListPresenterTest` wait for the room list instead of counting states.
- Message menu (Google Messages'): in a chat, long-pressing a message opens `messages/impl/omnia/OmniaMessageMenu.kt` over
  the chat instead of `ActionListView`'s bottom sheet (`ActionListView.omniaMessageMenu`, from `MessagesView`). Bubbles
  shrink while pressed (`omniaMessageMenuSource`, on `MessageEventBubble`'s modifier in `TimelineItemEventRow`, through
  `LocalOmniaMessageMenu`); `MessagesView.onMessageLongClick` calls `capture`, which draws the bubble into a graphics layer
  for a frame and takes its picture. The chat blurs (`omniaBlurredBy`, Android 12+) and dims, the picture glides from the
  bubble's place to where the reactions (above) and an action card (below) fit, and both pop out of its side; closing
  plays it backwards before the action runs. Without a picture (pinned list, bubble scrolled away) it's the sheet.
- Settings look (owner, 2026-11-14: Telegram's): `libraries/omnia/OmniaSettingsStyle.kt`. Settings' rows are
  `OmniaSettingsRow`s (tighter than Element's list items: a white icon on a coloured rounded square, the title, a
  one-line summary) in rounded cards (`OmniaSettingsGroup`, no grey band or section titles), in `PreferencesRootView`,
  `PreferencesAccountView` and `OmniaDeliveryCheckItem`. Appearance shows the theme as its summary and opens the choices
  in a menu (no `PreferenceDropdown`). Every row has a one-line
  summary (`omnia_settings_*_summary`), and the profile is Telegram's centred header with a camera badge
  (`user/OmniaProfileHero.kt`, instead of `UserPreferences`).
- `RoomListContextMenu` opens fully expanded (`skipPartiallyExpanded`): half open, its lower items couldn't be tapped.
- Layout (since 2026-12-29 the only one; Beeper's, with its floating bar, message bubbles over pinned chats and quotes above
  the reply, was a setting until then): pinned chats centred under a "Pinned" eyebrow with a hairline divider below
  (`OmniaPinnedChats`), no dividers between chats (`RoomListContentView`), a flat full-width navigation bar naming every
  list with an unread badge on Inbox and More last for the Spaces sheet (`OmniaNavigationBar` in `OmniaBottomBar.kt`, the Scaffold's `bottomBar` in
  `HomeView`), a search field under the title holding the filter chips' toggle (`OmniaSearchPill`,
  from `HomeTopBar`, sliding away with the filter chips as the list scrolls; `OmniaHomeMenu.filtersShown`/`onToggleFilters`),
  the title menu (`OmniaTitleMenu`) also offering 1-tap network switching, no repeated left avatar in 1-on-1 DMs (`omniaHidesIncomingAvatar`
  in `OmniaEventRowParts.kt`), no persistent inline add-reaction pill on bubbles (`TimelineItemReactionsView`), and the reply's quote inside its bubble, Element's
  (drawn as a fill with a leading bar, `omniaQuoteBar`, darkening in a bubble with light text).
  `OmniaSettingsGroup` draws a subtle hairline border and inset row dividers automatically (`OmniaSettingsStyle.kt`),
  Settings fades scrolling rows behind the gesture bar (`OmniaNavBarScrim`) and labels the Encryption badge (`OmniaSettingsBadge`),
  `OmniaAppearanceDialog` pins a compact live chat preview above a segmented light/dark mode bar and grouped cards,
  `OmniaMessageMenu` groups frequent actions into a compact quick-action bar at the top and tucks niche items behind "More",
  `OmniaChatMenu` puts Search in the top bar and groups overflow items with dividers/checkmarks,
  `OmniaSendViaComposerStrip` keeps a compact tappable network pill when the bar is hidden plus a 1-tap incoming-network mismatch hint,
  and `OmniaDetailsViews` / `OmniaAccounts` reuse `OmniaSettingsGroup` cards.
  Settings' section titles are smaller and accent-coloured (`ListSectionHeader`, designsystem), and letter avatars
  in dark mode are the bright tint with a dark letter, like Google Messages' (`TextAvatar`, designsystem). Also from the
  climb: read chats' names in regular weight (`RoomSummaryRow`), the unread marker a centred "New" pill
  (`TimelineItemReadMarkerView`), no health dot until the
  server's status is known (`OmniaHealthButton`), and a line above the message menu's destructive actions
  (`OmniaMessageMenu`).
- UI hill climb (`.claude/skills/ui-hill-climb`, from umitaltintas/ui-hill-climb, MIT): a blind jury of Claude subagents
  scores screenshots against other chat apps; `tools/omnia/e2e/ui_shots.py` (`--dark`, and `--tablet` with it for two panes; `--messy` for long names, right-to-left text, big counts and large text) takes them on
  the e2e emulator with seeded chats (people get randomuser.me portraits, cached in the e2e cache; letters when offline). Work and scores in `.ui-climb/` (git-ignored through `.git/info/exclude`).
- Font: `omniaFontFamily` (compound `tokens/OmniaFont.kt`, the phone's Google Sans Text, else Roboto) replaces
  `FontFamily.Default` in `TypographyTokens` (generated) and `CompoundTypography`.
- Albums: `timeline/groups/OmniaAlbums.kt` (`omniaAlbums`, called in `TimelineItemsFactory` before the grouper) joins
  photos and videos sent together by one sender into one `TimelineItemGalleryContent` event (Element's gallery grid and
  viewer), as bridges send an album one message per item; for Telegram messages it uses Telegram's own album ids.
- Telegram extras (`libraries/omnia/OmniaTelegramExtras.kt`): the album, bot buttons and reaction counts of each loaded Telegram message (asked again after 5 min),
  from omnia-server's `telegram-reactions` (`/extras`; `/press` presses a callback button). `TimelinePresenter` asks
  (`loadFor` in `messages/impl/omnia/OmniaTelegramButtons.kt`) and passes the albums to `TimelineItemsFactory.replaceWith`;
  `MessagesPresenter` sets `MessagesState.omniaTelegramButtons`, provided as `LocalOmniaTelegramButtons` in `MessagesView`
  and drawn under the bubble by `TimelineItemEventRow` (`OmniaTelegramButtonRows`, at least the bubble's width,
  `omniaBubbleWidthInto`; the sender's picture sits by their bottom; answers in `OmniaTelegramAnswer`).
  Telegram's reaction counts (a channel's never come over: the bridge can't say who reacted) are merged into each message's
  reactions in `TimelineItemsFactory` (`messages/impl/omnia/OmniaTelegramReactionCounts.kt`, the larger count per emoji,
  `AggregatedReaction.omniaCount`).
  A channel post with comments on has Telegram's comments footer inside its bubble, copied from Telegram/Nagram XF's
  `ChatMessageCell` (`OmniaWithCommentsFooter`, wrapping `MessageEventBubbleContent` in `TimelineItemEventRow`: a line, the
  latest 3 commenters' pictures overlapping, "N comments" or "Leave a comment", an unread dot, ›; `/extras`' `comments`,
  `commenters`, `comments_unread`; pictures from `/avatar`). It opens the comments (`/comments`, the discussion group's
  replies, which the bridge doesn't bring over; channels often put the link there) as a chat in
  `messages/impl/omnia/OmniaTelegramComments.kt`: the post on top, "Discussion started", day dividers, bubbles with
  pictures and names, answers quoting the comment they answer, photos and video previews (`/comment_media`), links (hidden
  ones too) as buttons, a menu (Reply, Copy, Open in Telegram through `tg://privatepost?...&comment=<id>`), translated (the
  post too) in a translated chat or from the top bar's translate button (`onToggleCommentsTranslation`), and a field that posts a comment or an answer (`/comment`, `OmniaTelegramExtras.sendComment`).
  Telegram links (`isOmniaTelegramLink`) tapped in a chat go through `messages/impl/omnia/OmniaTelegramLinks.kt` (from
  `MessagesView`'s `omniaOnLinkClick`): the service's `/resolve` (`OmniaTelegramReactions.resolveLink`,
  `MessagesState.omniaResolveTelegramLink`) gives the bridged room and post, opened as a matrix.to permalink; else a
  non-browser app (Telegram) opens it, also when the link names a message omnia doesn't have
  (`omniaTelegramLinkNamesMessage`: a discussion group's comments, unbridged history), which would only open its chat.
  A channel and its discussion group are connected (`messages/impl/omnia/OmniaTelegramLinkedChat.kt`, `/linked`,
  `MessagesState.omniaLinkedChat`): a channel has a floating One UI style Discuss button with the group's unread count
  (`OmniaDiscussButton`, under the jump buttons through `TimelineView.omniaFloatingButton`; no bar where
  `CantSendMessageBanner` would be), and the ⋮ menu (`OmniaChatMenu`) has "Discussion group" or
  "Linked channel"; a bridged one opens in omnia, otherwise in Telegram. Bridged pairs (`/linked_pairs`, worked out by the server every 12 h; `OmniaTelegramExtras.linkedGroups`, kept in
  SharedPreferences `omnia_telegram`, refreshed by `OmniaLiveSync`) are one chat-list entry, the channel
  (`OmniaRoomListArranger.isTuckedGroup`). A group's copy of a channel post (`/extras`' `channel_post`) has "View in
  channel" at the bottom of its bubble (`OmniaChannelPostFooter`, sharing `OmniaBubbleFooterContainer` with
  `OmniaTelegramCommentsFooter`; reactions sit `4.dp` below bubbles with a footer via `omniaHasBubbleFooter` instead of
  overlapping; opened as a permalink from `MessagesView`). When the discussion group is bridged in Matrix and holds the
  forwarded post, `messages/impl/omnia/OmniaTelegramMatrixComments.kt` (`OmniaMatrixDiscussionSession`) reads, streams
  live, replies, uploads media, and reacts directly through the group's Matrix room, falling back to `telegram-reactions`
  when unbridged or when the post isn't in recent history. Comments also show reactions, stickers, voice messages (played
  in place with synced `LocalOmniaPlayback` volume) and videos and files (`/comment_file`, downloaded to the cache and
  opened in the phone's app; `messages/impl/omnia/OmniaTelegramCommentMedia.kt`), and are read again every 15 s while
  open on the server fallback path. Reacting to a comment (tap a reaction or the menu's quick row; `/comment_react`, the
  user's own in `chosen`, shown at once by `withOmniaReaction`) and posting a photo, video or file (the clip button,
  `/comment_upload`, `OmniaTelegramExtras.sendCommentFile`, 20 MB) go through the same service when not Matrix-backed.
  Links in comments and Url bot buttons open through `MessagesView`'s Telegram link handling
  (`OmniaTelegramButtonsState.onOpenLink`). A discussion group's header names its channel
  (`MessagesViewTopBar.omniaLinkedChannel`); a tucked group's unreads are left out of the bottom bar's count
  (`OmniaRoomListArranger`). `ActionListPresenter.omniaOpenInTelegramAction` provides the single "Open in Telegram" menu
  entry for Telegram messages (including own messages in Telegram rooms).
- The focused message (a jump to a reply, search result or permalink) flashes its bubble and bounces once
  (`messages/impl/omnia/OmniaFocusFlash.kt`, provided by `TimelineItemRow` through `LocalOmniaFocusFlash`, drawn in
  `MessageEventBubble`) instead of Element's highlight band.
- `BaseRoom.setIsLowPriority` (api, `RustBaseRoom`, `FakeBaseRoom`).
- Reaction animations (Google Messages'): `messages/impl/omnia/OmniaReactionBurst.kt`. A message's newest reaction, under
  2 minutes old and not played yet in this process (`OmniaPlayedReactionBursts`; released again if stopped before it finished), plays its emoji's animation once the row
  is placed (`omniaBurstStyleOf`: love, laugh, wow, sad, angry, approve, fire, party, else a pop): a big emoji with particles
  (`OmniaReactionBurstOverlay`, over the bubble in `TimelineItemEventRow`) and the bubble's own move
  (`omniaReactionBurstBubble`). `TimelineItemRow` makes it (`rememberOmniaReactionBurst`, keyed by the emoji and sender, not the
  timestamp, which changes when your own reaction's local echo becomes the server's; not in the pinned list or
  selection mode; `OmniaReactionBurstPlayTest`), provides `LocalOmniaReactionBurst` and raises the row's `zIndex` while it plays.
  Two styles, chosen by Settings → App settings → Colours and chat style → "Google's reaction animations"
  (`libraries/omnia/OmniaReactionAnimation.kt`, SharedPreferences `omnia`, not synced). Classic is the above. Google
  plays Google's animated Noto Emoji (Lottie, `features/messages/impl/src/main/assets/omnia_reactions/`, CC BY 4.0,
  see its `NOTICE.md`) in place of the big emoji and its particles, for emoji with a file (`OmniaReactionGoogle.kt`,
  `OmniaGoogleReactionOverlay`); the bubble's move stays omnia's. Files were fetched from
  `fonts.gstatic.com/s/e/notoemoji/latest/<codepoints>/lottie.json`.
- Voice messages: the waveform seeks on a horizontal drag or a quick tap (`OmniaWaveformSeek.kt`, designsystem media,
  replacing upstream's touch filter in `WaveformPlaybackView`), so a long press on it opens the message's menu.
- Bubbles are at least 40dp wide (`MIN_BUBBLE_WIDTH`, upstream 80dp), so "ok" gets a snug bubble like Messenger's.
- `DefaultNotificationDrawerManager.clearReadRoomsNotifications` (run on every sync heartbeat) leaves notifications
  posted in the last minute (the room's unread counts can lag the push) and checks every room of a merged chat (its
  notification is under the main room).
- Read on another device: Synapse's push with only the new unread count (no event, sent to every pusher when a receipt
  changes the count; upstream drops it as invalid) is parsed by `FirebasePushParser`/`UnifiedPushParser.parseOmniaUnreadCount`
  (`pushproviders/api/OmniaUnreadCountPush.kt`) and handled by `PushHandler.handleOmniaUnreadCount` (`DefaultPushHandler`),
  which runs `push/impl/omnia/OmniaReadElsewhereCleaner`: it asks `GET /notifications` (`libraries/omnia/OmniaReadElsewhere.kt`,
  each room's newest entry's `read`) and removes the notifications of chats (every room of a merged chat) now read.
- Omnia strings live in `libraries/omnia/src/main/res/values/strings.xml` (`omnia_` prefix), not Localazy.
- Google push (gplay flavour): `DefaultEnterpriseService.firebasePushGateway` is omnia's Sygnal
  (`<homeserver>/_matrix/push/v1/notify`, omnia-server `omnia fcm-setup`). `FirebaseInitProvider` auto-init is disabled in
  `app/src/main/AndroidManifest.xml`, and `OmniaFirebaseBootstrap` / `OmniaFirebaseRuntime` initialises `FirebaseApp` at
  runtime from the `firebase` options fetched from `/_omnia/provision/client-config` (choosing `appIds.debug` vs
  `appIds.release`). It also supports UnifiedPush (ntfy) as a fallback. R8 rule for the optimised debug build:
  `app/proguard/common/omnia-firebase.keep`. Self-hosted ntfy (`omnia ntfy-setup`) is recommended over `ntfy.sh`, which
  rate-limits the push volume of many bridged chats.

## Upstream conventions

@AGENTS.md
