# Omnia for Android: known gaps

What Omnia's features don't do yet, or do differently from what you might expect. Grouped like the plan
(`omnia-server/docs/PLAN.md`, Phase 3). Keep this current: add a gap when a feature ships with one, and remove it
once fixed.

Nothing from groups B, C or D has been tested on a phone yet; only the unit tests have run.

## General

- **Calls on my other devices** (Settings → App settings): the phone with the SIM shows its calls on your other phones
  with omnia (ringing, then missed), a second or so behind. Only phones get them (no desktop notification yet); it
  can't answer or decline a call; the number needs call log access (without it the call shows as "Incoming call"),
  which Android may refuse to an app installed outside a store until "Allow restricted settings" is turned on in its
  app info.
- **Clipboard sync** (Settings → App settings): off by default; syncs plain text (up to 100,000 characters), copied
  images, and shared/copied files or multi-file bundles (zipped automatically, configurable up to 20 MB) between your
  own omnia devices via the server's device relay (`kind: "clipboard"`, binary blobs on `/_omnia/provision/relay/blob`).
  Supports independent Send/Receive toggles, separate Image and File toggles, a custom download folder (SAF, defaulting
  to `Downloads/omnia`), an optional always-on status bar notification (dedicated clipboard icon while active, kept off
  the lock screen, tapping opens Clipboard Sync settings; plus a separate high-importance clipboard-error icon that pops
  up on errors and auto-clears on recovery), and a Start-on-boot toggle. Automatic background capture on Android 10+ uses ADB-granted
  `READ_LOGS` + `SYSTEM_ALERT_WINDOW` (ClipCascade method), plus a 1-tap "Sync now" notification action and Android's
  "Copy to other devices" Share target (single and multiple files), and a Recent Clipboard Items history (up to 8
  items with Copy/Save actions in Clipboard Sync settings). Clips marked sensitive by password managers
  (`EXTRA_IS_SENSITIVE`) are never synced. Incoming text and images are auto-written to the clipboard by default.
  A clip over a limit says so and isn't sent. The newest clip that couldn't be sent is sent again once the server
  answers, for up to 20 minutes; it's only kept in memory, so it's lost if Android stops omnia meanwhile. With automatic
  capture, copies made within 2 seconds of each other are captured once (the newest).
- **Notifications per network:** each network gets its own Android notification channel (Settings → Apps → Omnia →
  Notifications), made the first time that network notifies, starting with the normal message sound. Messages from
  Matrix users, and quiet notifications, use Element's channels. Hidden chats and silenced networks are also filtered
  by the server's push rules (once `omnia server-features-setup` has run), so their pushes aren't sent; so are most ads
  (see Ad blocking). Merged chats and bridge noise are still only filtered on the phone, so such a push still wakes it
  and shows nothing.
- **The sender's network** shows in a notification as its logo and colour (the small icon) and its name in the header
  ("Telegram"), from the latest message's sender. A chat with several networks (merged) shows only the latest one's.
  Names of people have no network suffix, and the avatar has no badge.
- **Reaction notifications** ("Reacted ❤️ to “…”", like Messenger and Instagram): for reactions to your own messages.
  Unencrypted chats are pushed by the server (the emoji and message are read from the server when the push comes; if
  that fails, nothing shows). Encrypted chats are inspected locally while syncing (foreground or background
  opportunistic sync, since the server's push rule can't read encrypted reactions), so an encrypted reaction only
  notifies once the phone syncs that room within 10 minutes of it arriving. A reaction that's taken back doesn't remove
  its notification. On this phone's own sync a reaction notification stays until the chat is opened or it's swiped away
  (reactions don't make a chat unread); reading the chat on another device clears it through the unread-count push,
  below.
- **Read on another device:** reading a chat anywhere (another phone, a desktop client) removes its notification here,
  through the push Synapse sends when the unread count changes and the server's `/notifications` list. That push is
  normal priority, so an idle phone in Doze can get it late. A chat whose newest notification is older than the
  server's newest 100 stays. Untested on the phone as of 2026-11-20: whether Sygnal's FCM v1 path delivers this push
  (its event fields are null).
- **Replies to you** notify like a mention since reaction notifications turned on Synapse's MSC3664 (its
  `.im.nheko.msc3664.reply` rule).
- **Beeper look:** a purple accent instead of Element's green, purple bubbles for your own messages, rounder bubbles
  and no dividers between chats. Chats use Beeper's message layout (name above a group, avatar beside its last message,
  round bubbles with a tail, the replied-to message as a dimmer bubble above the reply with Beeper's curved line into
  it, no times unless you tap a message). The chat's header has the network's badge on the avatar and the network's
  name under the chat's (every network for a merged chat); the composer has a plain "+" and a borderless round field.
  In your own messages, mention pills are a light pill with white text and a voice message's play button is a white
  circle; polls and files were checked on the purple (in rendered previews, not on a phone). Other screens (room
  details, settings, the media viewer) are still Element's. Element X has no link previews, so there are none to style.
- **Colours** (Settings → Colours and chat style): accent, your and other people's bubbles, and dark and light
  backgrounds, from presets or a hex code. Synced to your other devices within seconds (the newest change wins). The accent's other shades are worked
  out from the one colour; Element's other colours (e.g. red for errors, green for verified) stay.
- **VS Code themes** (Colours and chat style → Theme, a `.json` or `.vsix`): a theme sets light or dark mode, so the
  phone's mode is ignored while one is selected. Only the keys T3 Code reads are used; success (green), avatar colours
  and network badges stay omnia's, and parts drawn by Android views (the composer's cursor, the splash screen) keep
  omnia's colours. Code blocks are highlighted only with a theme, by a small built-in highlighter (no grammars: comments,
  strings, numbers, keywords, types and function calls of common languages; descendant scope selectors like
  `source.python string` are ignored), not Shiki. Search results and message jump flashes both use the theme's find
  match highlight colours. Imported themes sync to your other devices (account data `themes`, at most 100; removing one removes it
  everywhere); only the reduced form (colours and highlighter colours) syncs, so a device that didn't import a theme
  highlights code with that and not the theme's full `tokenColors`. A `.tmTheme` referenced from `tokenColors` isn't read.
  The built-in Dracula PyCharm (T3 Code's theme) has no sidebar artwork (T3's starry sidebar) and no place for T3's
  pink message-action button or its update (cyan) colours.
  T3 Code mobile's themes (T3 Code, Material You, T3 Chat, Grove, Ocean, Ember, Iris) have no syntax colours (T3's
  palettes don't have any), no sidebar artwork, and omnia's own bubble is the theme's accent, not T3's message surface.
  Material You picks up a new wallpaper only when the app restarts or the theme is chosen again.
- **Chat names and photos** set in omnia (chat menu → Rename / Change photo) only show in omnia and are synced to its
  other devices; nothing goes to the network. They show in the chat list, chat and message search, the merge picker,
  the share and forward picker, folder previews, the chat's header, room details and notifications, and searching by the new name finds the chat.
- **Reels:** a reel plays in omnia's video player only once its bridge (Instagram, or Messenger's Meta bridge) has fetched
  it: ones it sent as a picture (backfilled ones, `com.beeper.unresolved_media`) are fetched when shown, and again when
  tapped after a failure (needs omnia-server's `provision` service with `resolve_media` allowed). A plain reel link (no
  bridge picture) can't be fetched, as Instagram gives reels only to a logged-in account, so it opens in Instagram's or
  Facebook's app. Untested whether the Meta bridge answers `resolve_media` for Messenger reels. Notifications for any
  message containing a reel link say "<name> sent you a reel", even if the message had other text. The chat list
  previews a message that's only a reel's link as "Reel"; one with other text shows the link.
- **Messenger and Instagram calls** show as a call card (needs omnia-server's patched Meta bridges, 2026-11-06), but
  can't be made or answered in omnia: tapping one opens the chat in Messenger (a DM at the person) or Instagram (its
  inbox only: the room doesn't know the Instagram thread). Calls bridged before the patch stay "Unsupported message".
  Your own calls say "Call again" and incoming calls say "Call back". Untested on a real call: the encrypted Messenger
  path is built from Meta's message format, Instagram's from the bridge's `IG_VIDEO_CALL_XMAT` notice.
- Signed release builds (`v*` GitHub releases, package `com.orvos.omnia`) install as a separate app from
  the debug builds, so moving to them means signing in again. Their version code is Element's version followed by the
  tag's omnia number (`v26.10.1-omnia.3` is 26.10.1, release 3), so up to 99 omnia releases of one Element version
  update each other.
- Push: the gplay builds (CI's) use omnia's own Firebase project through omnia's Sygnal; UnifiedPush (ntfy, best with
  omnia's own ntfy server) is the fallback.
- The app icon, splash screen and sign-in logo are the gradient "O" from a small (240px) image, so they may look soft;
  themed icons and the notification icon use a drawn ring in its shape.
- **Syncing omnia's settings** (archive, folders, hidden, merged chats, reminders, names, colours, notifications,
  favourite reactions, network status) between devices is near instant: the server's status service tells every device
  when one changes (a to-device message), and only while omnia is on screen. Until the server runs the updated status
  service, devices still check every 30 seconds; after the first message from it, every 5 minutes as a fallback.
- **Encryption:** new chats are not end-to-end encrypted (owner, 2026-10-30): new bridge portals, DMs, rooms and the note
  to self. Chats made before stay encrypted until the server's `omnia unencrypt-chats` moves them into new rooms: messages
  whose keys aren't in the key backup, deleted messages, and anything other than messages, reactions, stickers and
  polls (calls, room changes) aren't copied, and copied chats start read where the old ones were read.
- Bug reports go to omnia's server only once the owner runs `sudo omnia rageshake-setup`; until then sending one fails.
- Screenshot tests can't run (Git LFS files weren't copied), so Omnia's UI previews aren't checked automatically.
- Omnia's strings are English only.

## A. Foundations

- Sign-in is locked to the Omnia server; another homeserver can't be used.

## B. Chat list

- **Two panes** (tablets, open foldables): the chats under the open one (one opened from a link in another) keep running,
  as on screen; the preview before sending a photo stays in the right pane. Only tried on an emulator.
- **Codes** (verification codes): a chat goes to the Codes list while its latest message looks like a one-time code
  (a word like "code", "OTP", "verify" or "PIN" and a 4-8 digit number); codes made of letters aren't found. Chats
  you've sent a message in (a double-puppeted one from a bridged app counts; one sent from the network's own app without
  double puppeting doesn't), pinned chats and chats in a folder stay where they are, unless the code looks like a
  business's: sent by a short code, naming its sender ("Your Uber code") or worded like a one-time code. That's a guess: a
  friend forwarding a whole one-time code message goes to Codes until their next message, and a business with unusual
  wording you've written to stays in the inbox. A chat is checked with one server
  request when it first gets a code (and again after a newer one, if you hadn't written), and is in Codes until the
  answer comes. Notifications are unchanged, with a "Copy" button; the code isn't marked as read when
  copied. The inbox's room window still counts these chats, so a page can show a few fewer than 150. omnia-windows
  has the same rules.
- **Network badges:** the network comes from the server's room map (the bridge's own `m.bridge` state), else from the
  room's creator or members (sliding sync doesn't fetch `m.bridge`). The map is rewritten at most every 2 minutes, so a
  brand-new chat may take that long to get a badge if its members don't show the network.
- **Instagram** chats come from `@instagrambot` (mautrix-instagram); `@metabot` only does Messenger.
- **Sorting by latest message:** the inbox loads the newest 150 chats (by the server's room map) and the next 150 as
  you scroll near the end, plus every pinned and unread chat and request; other lists (archive, a network, a folder,
  hidden) and the merge picker load every chat. A low priority chat older than the loaded ones shows once its page loads,
  so normal chats can still appear above the Low priority section as you scroll. A chat you just wrote in on another
  device shows at once only if it's among the phone's 50 most recent; otherwise it can take up to 2 minutes (the room
  map's update). The merge suggestion in a chat's menu only looks at the loaded chats. Without the room map (or with
  fewer chats than a page) every chat is loaded, as before. A chat whose latest message isn't known keeps the server's
  position.
- **Chat order** only counts messages: joins, accepted requests, room changes and bridge-bot housekeeping don't move a
  chat. When one of those is a chat's latest event, its preview is blank or shows it, and the app uses the last message
  time it or the server knows (the server's map is up to 2 minutes behind), or looks it up in the chat (a moment after
  it appears) if neither does.
- **Filter chips** only appear for networks that have chats.
- **Inbox sections:** pinned first and low priority last, under a "Low priority" header. There's no header for the rest.
- **Archive:** stored in account data; archiving on another device shows here within seconds. An archived chat comes back as soon as a newer message arrives (by design).
- **Wrong network warning** in a merged chat checks typed messages, attachments/files, voice messages, polls,
  locations and GIFs, and knows the other person's latest network from the messages loaded in the chat.
- **Mark as unread** on a merged chat marks only its main room. It still shows as unread, because the merged chat is
  unread if any of its rooms is.

- **Folders:** a folder groups its chats only in the unfiltered chat list; a network filter or the archive shows
  the chats themselves. Tapping a folder expands it in place under its row (a pinned folder expands at the top of the
  list), and long-pressing then dragging a chat (or multi-selection) drops it into a folder, out of an expanded folder
  back to the plain list, or onto the pinned strip to pin it. Folder changes from another device show within seconds.
  A folder can be pinned (its menu), which puts it with the pinned chats' circles above the inbox (at the top of other
  lists). Chats can't be reordered inside a folder.
- **Muting a folder** mutes each of its chats. Unmuting (or taking a chat out) sets them back to the default
  notification setting, not to what they had before. A chat added to a muted folder on another device isn't muted
  until it's added again here.

- **Hidden chats and folders** don't show in search. Hiding is stored in account data,
  and another device shows the change within seconds.
- **Pinned chats** are Element's favourites (the chat menu says "Pin"; room details still say "Favourite"). They show as circles only in the inbox
  with no network filter; elsewhere they're at the top of the list. A pinned chat inside a folder stays in the folder.

- **Bottom bar and Spaces sheet** (Beeper's): Edit in the Spaces sheet (or a long press on the bar) picks up to 4 lists for
  the bar and their order (the arrow moves a list one place towards the start; no dragging). The choice syncs to every
  omnia device (account data `bottom_bar`); until one device has changed it, each keeps its own. Matrix spaces have their
  own sheet ("Matrix spaces" in the title's menu), where a space opens the space instead of filtering the inbox by it.
  Networks in the Spaces sheet have no ⋯ menu (use the Accounts sheet). Send later
  lists chats with messages this phone will send; Requests lists invites (they still show in the inbox too).
- **Reminders** are set from the chat menu (quick times or any date and time). The bottom bar's clock button lists
  chats with reminders, soonest first, and those chats show the reminder's time on the chat list. Alarms are inexact (Android may delay them a few minutes);
  they're set again when the phone restarts, and one that came due while it was off shows straight away (if less than
  a day late). A reminder set on another device is picked up within seconds while Omnia is running.
- **Snooze** (Remind me with "Hide Until Then" on) hides a chat until its time (or until a new message), then brings it back at the top of the inbox, marked
  unread, until it's read. Snoozed chats are listed in Reminders. A chat has one reminder or one snooze, not both. The
  chat only comes back while omnia is open (the notification still comes on time), and a folder's preview still shows
  the snoozed chat's messages. Multi-select supports Snooze with quick times or a custom date/time picker.
- **Typing in the chat list** shows only for chats on screen (and pinned or merged ones), as the server only sends
  typing for those, and only from networks whose bridge passes typing on. No online or "last seen" status: the
  bridges don't send presence.
- **People** guesses who is who from phone numbers (only WhatsApp's people and chats named by a number have one) and
  from names that only one numbered person has, so two people with the same name and no numbers (Telegram, Instagram)
  are still one entry until "Not this person" on their contact card. Contacts are made only from omnia's chats, not the
  phone's address book, and hold no details of their own besides a name. Group chats aren't listed. People are sorted
  A–Z (with `#` last) and can be filtered with the search box at the top; opening a chat for a person with multiple
  chats shows network tabs under the chat header to switch between them.
- **Delivered marks** need `sudo omnia delivery-status-setup` on the server (the bridges then send a receipt per
  message). Only the last message you sent shows the filled check; a refused one shows a red mark wherever it is. In a
  merged chat each room tracks its own network's receipt independently. Discord's older bridge may not send them.

- **Note to self** is made about 30 seconds after Omnia first starts, then pinned and given a bookmark picture once
  (unpinning it or changing the picture sticks). If you leave it, it isn't made again.

- **Top messages** (reactions button at the top of a chat) loads the chosen period's history first, which can take a
  while in busy chats (Stop keeps what's loaded). It stops after 400 pages, ranks by total reactions (each emoji from
  each person counts once) and shows the top 100. Loading history also loads it into the chat itself.
  Telegram chats are ranked by Telegram's own counts once the server's `telegram-reactions` service is set up (`sudo
  omnia telegram-reactions-setup`); it reads at most the newest 3000 messages of a chat, and a Telegram message the
  bridge never imported is listed but can't be opened in the chat. Other networks only count the reactions their bridge
  brought over (only each chat's last 100 messages were imported).

- **Notifications per network** (bell on each network in the Accounts sheet): all messages, mentions and replies only,
  or off; synced to every device. The server turns it into push rules, so a silenced message isn't pushed. "Mentions"
  on the server only lets through messages that mention you in Matrix's way (`m.mentions`, which the bridges set); a
  reply to you that doesn't mention you is still shown by the phone if its push came for another reason. A network's sound and vibration are Android's settings for its channel, which only exists once that network
  has notified. The same levels are in Settings → Notifications, which lists the networks that have chats; there, the
  Muted chats list shows the chats muted in omnia (each room of a merged chat on its own), sorted with timed mutes
  soonest-first ahead of permanent mutes, with search. The
  screen has no switches for calls, `@room` or invitations (calls aren't supported; the other two keep their value).

- **Showing deleted and hidden messages** (chat ⋮ menu): one toggle for both, for every chat, kept on this phone only
  (not synced); off by default. Hidden messages (bridge notices, joins and profile changes the bridge copies, ads) show as
  Element draws them, with nothing marking them as normally hidden; chat previews, search and notifications still leave
  them out. While it's off, others' deleted messages show as "Message removed" (copies are still kept, so turning it on
  shows them).

- **Deleted messages** stay readable while "Show deleted and hidden messages" is on (dimmed, marked "🗑 Deleted"). In unencrypted chats the server keeps them, so one
  deleted before this phone saw it is read back from the server when the chat shows it (a moment later; the server must
  have run `omnia server-features-setup`, and only the server's admin account can read them). In chats still end-to-end
  encrypted, only messages this phone saw before the deletion (in a notification or in the open chat) can be shown;
  others show as "Message removed". Copies are kept on the phone only, for 30 days, and not for your own
  messages. Photos, video thumbnails and videos up to 10 MB are downloaded as the message arrives and kept for 7 days
  (500 MB at most, oldest dropped first; in the cache folder, so Android may clear it when storage is low); older
  media, longer videos, voice messages and files show only while the server still has them. No media is downloaded
  ahead for hidden chats or Telegram groups and channels (they still are once you open the chat). Kept media is fetched
  15 seconds after the message is seen, so a photo the chat shows meanwhile is downloaded once for both; a kept video plays
  from the phone, but one played within those 15 seconds (streamed) is downloaded again to keep. Chat list previews, replies quoting a deleted
  message, search, pinned messages, thread previews and the media viewer's gallery still treat it as removed; one
  photo of an album may show without its "Deleted" mark. The kept copy is the latest version this phone saw.
- **Favourite reactions** (hold a reaction in a message's menu): tap to remove, hold and drag to move, new ones go at the
  end.
- **Gboard's emoji design** comes from Play services' emoji font, downloaded on first start: until it's loaded (or on a
  phone without Play services) emojis are the phone's own.

- **What each network supports** comes from the bridges, copied by the server every 30 minutes (needs `omnia
  status-setup`; without it there are no limits). A message's menu leaves out what its network can't do: edit (and
  past its time limit), unsend, reply in thread, end poll; reactions are limited to what the network takes. Polls and
  location are hidden from + when unsupported. A photo or file sent with text always goes as two messages: the file, then
  the text; multiple photos/videos/files picked together (Labs → Galleries) are sent as separate media messages in order
  instead of `dm.filament.gallery`, which bridges reject. A message longer than the network takes gets a warning above the composer (counted on the text as typed,
  so formatting can make it a little off). A file the network refuses (its type, or too big) is stopped on the
  attachment screen with a message saying why. Photos and videos are only checked by type, as they're shrunk before
  sending; video length limits aren't checked. Not yet: showing fallbacks (e.g. "will send as text").

- **Multi-select on the chat list** (Select in a chat's menu): read/unread, pin, archive, timed mute (1 hour / 8 hours /
  1 week / Always), snooze (quick times or custom date/time), move to folder, low priority, hide, and Select all / Deselect all,
  for every selected chat. Not tried on a phone yet. No drag to select; folders, invites
  and knocks can't be selected. Each action ends the selection, and a chat that leaves the list (archived, hidden) drops
  out of it. Hide, archive, mute and snooze write all selected chats in a single account-data update.

## F. Accounts

- The Accounts sheet shows each network's status (connected, reconnecting, logged out, error, bridge not running)
  from the server's status service, and a banner above the chat list says when a network needs you; the server also
  messages you in that bridge bot's chat (it notifies). Needs `omnia status-setup` on the server once; without it, a
  network counts as connected if it has chats. The status shows as soon as the server publishes it while omnia is open.
- The top bar's health dot and "last message" times only know that messages reach the server: a network can still
  drop single messages without anyone noticing. "Quiet" needs two weeks of a network's messages to learn its pace
  (30 busy 10-minute spells), so it never fires for networks that rarely get messages (more than a day apart), and
  nothing reconnects a quiet bridge by itself.
- **In-app account management** (Accounts sheet): tapping any network opens its in-app management view (connection
  status, individual logged-in accounts from `v3/whoami` / Discord `v1/ping`, per-account Log out, Reconnect, Add
  another account, and notification settings) without redirecting to bridge bots. "Log in" opens omnia's own login
  window (needs `omnia provision-setup` on the server): forms (password, phone, 2FA codes, choices; work with
  password-manager autofill), QR codes, pairing codes and emoji, website sign-ins in a WebView or the server's login
  browser, and Discord's token (from discord.com in the server's login browser, or pasted; without that browser, from
  discord.com on the phone, which Discord may end at once). Not yet: steps that need a request's body or a
  bridge's "special" source, `client_http` and `webauthn` steps (only unsupported steps offer the bot chat as a last
  resort), and passkeys. A QR code must be scanned from another device (Signal only offers one). Not tested on a phone
  yet.
- **Before a login runs out:** WhatsApp's phone not seen for 12 days (WhatsApp unlinks it at 14), Google Messages'
  phone not answering, or Google Messages not the default SMS app show as "needs your phone" (amber dot, banner, the
  bridge's own words in the Accounts sheet), and the server says so once in the bot's chat. Only what the bridges
  report: other expiries (Google signing a Workspace account out, Meta checkpoints) still show only once logged out.

- Notifications: the troubleshooter's push loopback test can time out even when real notifications work (it sends a
  fake event; Google delivered it late or not at all on 2026-10-25). If real messages arrive late and in bursts, check
  the phone's Tailscale exit node: exclude Google Play services from it (docs/SETUP.md in omnia-server, Google push).

## G. Search

- Search is Element X's (the search button on the chat list): chats by name, and messages in every chat through the
  Rust SDK's index on the phone. Only messages the phone has seen are indexed, so older history only becomes
  searchable once it has been loaded (Element backfills the index in the background). The server's search (Synapse's,
  unencrypted chats only, their whole history) adds its results after the phone's, newest first; it matches whole words
  (Postgres full-text search), and its results show the network badge but may lack the sender's photo.
- The searched words are highlighted in message results and media captions (at the start of words, ignoring case and accents), and a
  long message is cut to show its first match.
- Results show the network's badge. Opening a search result from a merged chat's secondary room opens the merged chat
  itself (its main room); if the matched message isn't yet loaded in the merged live timeline, it focuses in that room's
  own timeline until you jump back to the newest messages.
- Bridge housekeeping and Telegram ads are left out of the message results, as they're hidden in the chats. A
  bridge problem you have to act on (like being logged out of a network) still shows.

- **Send later** ("+" → Send later in a chat): in an unencrypted chat the server holds the message and sends it on
  time, phone on or off (up to 90 days ahead; Markdown isn't formatted then, it goes as plain text, and the chat's
  outgoing translation isn't applied). In an end-to-end encrypted chat, or if the server refuses it, the phone sends
  it: only once the phone is on and online at or after the chosen time (Android can run it a few minutes late). Scheduled messages
  show above the composer and can be cancelled. One the phone sends leaves the list only once it's sent: if it can't
  be sent (no connection, an error), it's retried with growing waits for a few hours, and after that each time omnia
  starts; it may show in the chat as not sent meanwhile. The chat's outgoing translation isn't applied to it either.
  The ones the server holds show on every omnia device (read when
  a chat opens and every few minutes), and cancelling one on any device cancels it; the ones the phone sends (encrypted
  chats) are kept on that phone only. Any date and time can be picked. It starts from what's in the composer (which is cleared once it's scheduled) and
  is a reply if the composer was replying. Text only (Markdown formatting works), no files.
  In a merged chat it goes to the Send via room chosen when it was scheduled.

## Translation

- Translating a whole chat is in the chat's ⋮ menu ("Translate chat"); the bar then shows at the top. One message can be
  translated from its long-press menu ("Translate"; a photo's, video's or album's caption too), until the app closes.
- With translation on, a chat's bar ("Translate to …") translates everyone else's text
  messages in the loaded part of the chat, and newer ones as they arrive, until "Show original"; the chat list's
  preview for that chat is translated too. "Translate my messages into …" on the bar translates what you send (text
  messages, replies and captions; not edits or polls) into the chat's language, as plain text. Captions are translated
  like messages; translations lose formatting and links.
- Translation is done by Telegram first (its free per-message translation, through the server's `telegram-reactions`
  service, which needs `sudo omnia telegram-reactions-setup`; every network's messages go to Telegram), the messages on
  screen first, then the newest, in batches of up to 12, two at a time. When Telegram asks to wait (or the service
  isn't set up or reachable), it isn't asked again for as long as it said (10 minutes otherwise): Gemini translates if a
  key is set (bar's settings button; a free Google AI Studio key, aistudio.google.com/apikey, no card needed; on the
  free tier Google may use the texts to improve its models, and past its limits it isn't asked for 5 minutes),
  otherwise ML Kit on the phone, downloading each language (~30 MB) the first time; the bar says while it downloads,
  and why when translating fails. Messages already in your language aren't sent anywhere (ML Kit tells the language on
  the phone). Auto-detection (and showing the offer banner on its own) waits for at least 3 foreign-language messages,
  while "Translate chat" in the chat's ⋮ menu can be triggered manually anytime (even with fewer than 3 messages, and
  detects the chat's language from those messages too).
- The chat's language is guessed from its last 30 messages. Translations are kept on the phone (up to 4000, in app storage that isn't backed up), so a chat isn't translated
  again after the app restarts.

## C. Inside a chat

- **Albums:** the Telegram bridge sends an album as one message per photo or video, with nothing linking them. For
  Telegram chats omnia asks the server's `telegram-reactions` which album each message is in, so those albums are exact
  (needs `omnia telegram-reactions-setup`; until the answer arrives, and in other networks, omnia guesses). The guess:
  photos and videos (not GIFs) from the same sender, sent within 5 seconds of each other with nothing in
  between, show as one grid (up to 10). Two separate photos sent quickly can join, and an album sent slowly can split.
  The grid is its oldest photo's message: a long press, reply, reaction or delete acts on that photo only (the grid
  shows every photo's reactions), and jumping to another photo of the album from a reply or search finds nothing.
- **Ad blocking** (Settings → App settings → Ad blocking):
  - **Marked ads:** Telegram posts with an ad hashtag (#ad, #promo, #реклама, #广告…, the "Telegram Ad Filter"
    userscript's list and a few more), an "erid", "Реклама" with the advertiser's tax id (ИНН/ОГРН), or a sponsor phrase
    ("на правах рекламы", "партнёрский пост", "sponsored post"…) are hidden in chats, chat previews, search and
    notifications. Ads with none of these show until reported. A channel's "Реклама: @manager" footer alone doesn't
    count, so its other posts stay. Can be turned off.
  - **Reported ads** ("Report as ad" in a message's menu) hide that message and, from then on, bridged people's messages
    with the same or nearly the same text (60% of their words in common, exact for short ones) or a link the user
    ticked, on every network. Only text and captions are compared: a photo ad reposted without a caption, or one
    reworded more than that, shows again.
  - **Mistakes:** "Recently Hidden" lists up to 50 ads hidden in opened chats (persisted locally across restarts, not
    the ones only filtered from notifications or previews); "Not an ad" shows one again
    and never hides it. A message hidden by mistake that isn't in that list can't be found. Removing a reported ad
    shows messages like it again.
  - **Server:** once deployed, the server's push rules stop marked and reported ads from notifying or counting as
    unread, for chats whose messages it can read (not end-to-end encrypted ones, where the phone drops the push). A
    phrase split over a line break, a reported ad matched only by the app's 60% rule (the server needs its 4 longest
    words) and "Not an ad" (too late for a push) still reach the phone and are dropped or shown there. A chat whose
    latest message is a hidden ad shows no preview.
  - Settings and reports sync to the other omnia clients; another device's change can take up to 5 minutes, or until
    the server pokes.
  - Telegram's own sponsored messages never come over: the bridge only fetches them for clients that say a chat is open,
    which Matrix has no standard way to do.
- **Telegram reactions**: a channel's reactions never come over the bridge (Telegram doesn't say who reacted), so omnia
  shows Telegram's own counts from the server's `telegram-reactions`, looked up as messages load and again every 5
  minutes. Holding a reaction lists only the people Matrix knows of (none in a channel), and a reaction you just added
  can count once too few until the next look-up.
- **Telegram bot buttons** (the bridge drops them) come from the server's `telegram-reactions` and show under their
  message: links open, copy buttons copy, other buttons are pressed on Telegram by the server's own Telegram device
  (the bot's answer shows as a toast or dialog), and a bot's reply keyboard is shown under the message that sent it
  (tapping a button sends its text). Payment, game, inline-query and similar buttons open the message in Telegram, as
  do buttons that need the Telegram password. Buttons the bot changes show after the next look-up (right after a press,
  or when the chat is opened again; at most a minute old on the server). They show in a chat only for messages that
  have loaded, and only once one of them is from a Telegram user.
- **Telegram comments**: a channel post's comments (its discussion group) don't come over the bridge. omnia shows
  Telegram's comments footer in the post's bubble (after the same look-up as the buttons, so it appears a moment after
  the post) and reads the comments from the server's `telegram-reactions` when tapped: at most the first 200, with
  pictures, photos, stickers (their still picture: animated ones don't move), video previews, voice messages (played in
  place) and reactions. Tap a reaction, or pick one from a comment's menu (Telegram's default seven; no picker for
  others), to react; one reaction each, like Telegram without Premium, and a group that doesn't allow it says so. A video
  or file is downloaded and opened in the phone's app for it; past 50 MB, or with no app for it, it opens in Telegram.
  Comments posted from omnia have no formatting; a photo, video or file (the clip button, up to 20 MB, one at a time,
  with the field's text as its caption, at most 1024 characters) is sent as Telegram decides from its name (no voice
  messages). They come from the server's own Telegram device, signed in as you. While open, the comments are read again
  every 15 s.
- **Telegram links** (t.me, telegram.me, `tg://`) tapped in a chat open the linked chat in omnia when it's bridged, at
  the linked post when the bridge has it (asked of the server's `telegram-reactions` `/resolve`, which needs the
  updated service; a username is looked up on Telegram at most once a day). Otherwise they open in a Telegram app
  directly, not the browser (the browser if the phone has no Telegram app, or on Android 10 and older without one of
  the usual Telegram apps). Bot start links, share links and invite links to chats you're not in open in Telegram. Links
  in Telegram comments and bot buttons open the same way (a link that opens a chat closes the comments first). A post in
  a forum topic opens the forum's first room.
- **Telegram channel and discussion group**: a channel's floating Discuss button opens its discussion group, a group's
  header names its channel (tap it to open the channel), and each one's ⋮ menu opens the other, in omnia when the bridge
  has it and otherwise in Telegram. When both are bridged the chat list shows only the channel (the group still shows
  when you pin it, put it in a folder, or search for it); the group's unread messages show on the Discuss button, not in
  the bottom bar's number. Which channels and groups go together is worked out by the server
  every 12 h, so a newly linked pair takes up to that long. The group's copies of the channel's posts have "View in
  channel" at the bottom of the bubble, which opens the post (in Telegram when the channel isn't bridged). When the
  discussion group is bridged and holds the forwarded post, opening comments reads, updates live, posts, uploads media,
  and reacts directly through the group's Matrix room; otherwise (unbridged group or unbridged older post) it falls back
  to Telegram through the server's `telegram-reactions`.
- **NSFW mode** (eye button on the chat list's top bar, or "Hide photos and videos" in a chat's ⋮ menu) blurs every
  photo, video and sticker, your own too; tap one to show it until you leave the chat. It is Element's "Show media in
  timeline" setting (Settings → Moderation and safety) set to Off, so it syncs to your other devices, and notifications
  don't show pictures meanwhile. Turning it off sets that setting to "Always", even if it was "In private rooms" before.
  Pinned messages' banner and the room's media gallery still show pictures.
- **Times between messages** (like Google Messages): each day's divider shows the time of its first message
  ("Yesterday · 9:15 pm"), and a message sent an hour or more after the one before it on the same day gets a small
  time above it. The hour is fixed (no setting). Bridge housekeeping that's hidden doesn't count as a message.
- **RCS or SMS:** in a Google Messages chat the composer says "RCS message" or "Text message", from what the bridge
  reports for the chat (copied by the server's status service, so a new chat, or one that switched between RCS and
  SMS, can take up to its next copy). Single messages aren't marked, and end-to-end encrypted RCS isn't told apart
  (the bridge doesn't say).
- **Send order** covers the part of the chat that's loaded. Loading older messages can still move a backfilled
  message further up.
- The read marker stays with the message it followed in the server's order, so after reordering it can sit in an
  odd place.
- The pinned messages list is in send order too, with bridge noise hidden.
- **Imported history:** the "not encrypted" mark is hidden only when the event's original JSON is available to check
  for `<namespace>.import_source`.
- **Device warnings** ("sender doesn't match the device's owner", unknown or unverified device) are hidden on
  messages from bridge users and on your own messages the bridge copied in from your phone. The networks don't say
  whether a message really came from that person's device, so there's nothing to show instead. Matrix-to-Matrix
  messages still show them.
- **Bridge noise** hidden:
  - The bridge bot's connection updates.
  - Room setup by the bot.
  - Bridge users joining or changing their profile.

  Not hidden:
  - Your own join when a bridge creates a chat.
  - Notices in other wording.
  - Noise from bridges whose bot isn't called `@<network>bot`.
- Connection updates are recognised by mautrix's English text ("State update for …"). If mautrix changes the
  wording, they show again.
- Network-specific polish isn't done.
- **Video streaming:** videos in the full-screen viewer play while they download, from omnia's server (`omnia
  media-setup`); nothing is kept on the phone. Only media stored on omnia's server streams (all bridged media is); others,
  and every video while the server's media service is off, still download whole first. A streamed encrypted video's
  hash isn't checked (it would need the whole file). Save, share and "Open with" download the whole video first, with
  no progress shown. Videos in the chat itself still only show a thumbnail. The player has Telegram-style controls: big
  play/pause, 10 s skips (also double-tapping the left or right third; the middle still zooms), hold for 2×, speed
  (1×, 1.25×, 1.5×, 2×, 0.5×, remembered locally between videos), a landscape button and a spinner while it waits for data.
  Double-tapping waits a moment before a single tap shows or hides the controls.
- **"Too large file" notices** (Telegram files bigger than the server allowed when they came over) can't be fetched
  again; tapping one opens the message in Telegram, which needs the `telegram-reactions` service signed in.

- **WhatsApp polls** came as text before the bridge's `extev_polls` was turned on (omnia-server `config/whatsapp.yq`,
  `sudo omnia repatch whatsapp`); since then they're polls you can vote on. Those older text polls can't be voted on: tapping one
  opens WhatsApp: at the person's chat in a DM (their `wa.me` link), or just WhatsApp for a group or a contact known only
  by their LID, as WhatsApp has no link to a group or a message.
- **Chat themes** (a chat's ⋮ menu → Chat theme): a preset colour, custom `#RRGGBB` hex colour, or a photo (with a 0–60%
  dim scrim) whose colour the theme is made from.
  Both omnia's (Compound) colours and Material 3's colour scheme update inside the chat. There's no manual crop for the photo (it's centred and cropped to the
  screen), and the chat list doesn't show a chat's theme. The photo is a 1600px JPEG
  on omnia's server, loaded like any media (so it may flash in on first open).
- **Link previews** (a card under a text message's link): not tried on a phone yet. Previews the bridges send come with
  the message; for the rest the homeserver is asked, and Synapse's URL previews are off until turned on (no card then;
  a failed ask is retried after 10 minutes, and answers are kept in a bounded in-memory LRU cache). Only the first link, only plain text
  messages (not notices, emotes or captions), not in the pinned messages list. Instagram and Facebook reel links stay
  reels. Can be toggled off in Settings → Link Previews; a long press on the card opens the message's menu and a tap opens the link.

- **KLIPY GIF picker** ("+" → GIF in a chat): searches and sends trending or searched GIFs from KLIPY (capped at 6 MB;
  hidden if the network doesn't accept `image/gif`). Uses the runtime KLIPY key from `/_omnia/provision/client-config`, or a runtime key entered in Settings → KLIPY API Key; without either, the picker explains GIFs aren't configured in that build. Not tested on a phone yet.
- **Multi-select in a chat** (Select in a message's menu): Copy, Forward and Delete. Not tried on a phone yet. At most 10
  messages (upstream's limit). Delete stays enabled whenever at least one selected message can be removed, skipping
  any that can't be removed (and confirming "Delete N of M messages?" when some are skipped). Copy leaves out messages with no text. Forward in a merged chat uses upstream's forward flow, which isn't
  tried with messages from several networks. Not in the pinned messages list. Delete asks once and removes without a reason.

## D. Merged chats

- **Merges made on another device** show within seconds.
- **Main room only:** a merged chat's name and avatar (unless renamed in omnia), room details, drafts and polls history
  are the main room's. Pinned messages, threads and the media gallery merge across all rooms of the merged chat. Its
  header shows every network's logo, and typing notices come from all its rooms (people only on another network may show
  by their ID).
- **Main room settings:** favourite, low priority, archive and notification settings apply to the main room, and
  the chat list sorts the merged chat by them.
- **Unmerging** splits the whole merged chat back into separate chats. To take one room out, open "Merge with another
  chat" on the merged chat and tap the room under "In this chat"; if it was the main room, the next one becomes main.
- **Opening a message from another room** of the merged chat by link (permalink, or jumping to a reply's original)
  stays inside the merged chat: if the message is already loaded in the merged timeline it scrolls right to it, and if
  not loaded it opens that room's focused timeline (an SDK per-room timeline constraint) until you go back to the newest
  messages.
- **Notifications** from a merged chat show as one chat (its main room's). Replying from the notification sends
  to the room of the latest message in it.
- **Network marks** on a merged chat's messages are a small badge beside each bubble. "Show networks" turns them on or
  off for every merged chat on this phone (not synced).
- **Loading older messages** loads every room together. Messages are held back until every room has loaded back to
  the same time, so scrolling up in a merged chat can take a few loads before older messages appear.
- **Reading** marks the other rooms read up to the time of the message read. Messages in another room that aren't
  loaded aren't marked.
- **Suggestions** appear in the merge picker, and the best one is offered in the chat menu ("Merge with …"). They match:
  - names, ignoring case, accents and "(…)" endings
  - phone numbers from a name that is a number, or from a WhatsApp contact's id

  Signal, Telegram and Google Messages numbers aren't used unless they appear in the name.

## H. WhatsApp statuses

- **Stories** show only in the WhatsApp space (the WhatsApp network picked in the Spaces sheet or its chip, the inbox,
  no folder open): circles above the chats for everyone who posted in the last 24 hours, yours first ("My status"),
  then the ones you haven't seen, with WhatsApp's green ring split per status. Tapping opens the viewer: tap the right
  for the next, the left for the previous, hold to pause, swipe down to close; the chat button opens the status chat.
- They're read from the bridge's "WhatsApp Status Broadcast" room (found by its name), which no chat list shows any
  more (search still finds it). The last 24 hours are read again whenever a new status arrives, up to 20 pages back.
- Which ones you've seen is kept on this phone only (WhatsApp isn't told you saw them, and other omnia devices don't
  know). Photos show as they load; videos are downloaded whole first (no streaming); text statuses get a colour of
  omnia's, as the bridge doesn't bring WhatsApp's background colour or font. You can't reply to or react to a status,
  or post one (the bridge is set not to send statuses). Not tested on a phone yet.
