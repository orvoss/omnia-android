#!/usr/bin/env python3
"""Screenshots of omnia's main screens for the UI hill climb (`.claude/skills/ui-hill-climb`).

Same setup as the emulator tests (run.py): a throwaway local Synapse with fake bridged chats and the `omnia-e2e` AVD,
so every round shows the same screens with the same data, never the owner's account. Writes six PNGs to --out:

  inbox-light.png  inbox-dark.png  chat-light.png  chat-dark.png  menu-dark.png  settings-light.png

With --dark, only the dark screens: inbox-dark.png  chat-dark.png  menu-dark.png  settings-dark.png (the owner judges
dark mode only since 2026-11-14), and the chat list's long-press menu, chatmenu-dark.png.

With --dark --tablet (or only these, with --tablet alone), also the emulator's window as a tablet's (1280 x 800 dp): tablet-inbox.png and
tablet-chat.png, the chat beside the list, and tablet-photo.png, a photo over both; then folded to a phone's size with
the chat still open, tablet-folded.png.

With --messy, only awkward data (never judged; look at them yourself): long names, right-to-left text, big unread
counts, a failed send, words without spaces, each screen at the normal and at 1.5 times the text size (messy-*.png,
messy-large-*.png), and with --tablet also in two panes.

The APK must be the test build (see README.md). Run it with sufficient memory for the emulator; the
skill's SKILL.md has the command.
"""

import argparse
import base64
import json
import re
import sys
import tempfile
import time
import traceback
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from omnia_e2e import device, scenarios  # noqa: E402
from omnia_e2e.server import BASE_URL, CACHE, Synapse, bridged_chat, q  # noqa: E402

MINUTE = 60_000
HOUR = 60 * MINUTE

# The chat the chat screen shots open.
FEATURED = "Mia Ramos"


# People's pictures: randomuser.me's portraits (free for mock-ups), downloaded once into the e2e cache. Real apps' shots
# (the jury's references) show photos; letter avatars marked the test data down (UI hill climb, round 5). Offline, the
# chats keep letter avatars.
PORTRAITS = {
    "tester": "men/32", "dev": "men/75", "jonas": "men/22", "priya": "women/90", "alex": "men/46",
    "sam": "men/11", "ellie": "women/26", "omar": "men/85", "mia": "women/44", "tom": "men/52", "lena": "women/12",
    "noor": "women/57",
}


def portrait(key):
    if key not in PORTRAITS:  # Mum: randomuser's portraits are young adults; a letter avatar is realistic too
        return None
    path = CACHE / "portraits" / f"{PORTRAITS[key].replace('/', '-')}.jpg"
    if not path.exists():
        try:
            with urllib.request.urlopen(f"https://randomuser.me/api/portraits/{PORTRAITS[key]}.jpg", timeout=20) as resp:
                data = resp.read()
        except OSError as e:
            print(f"  no picture for {key}: {e}", flush=True)
            return None
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    return path.read_bytes()


def set_picture(user, key, room=None, bot=None):
    """Gives [user] the portrait [key] (and [room] the same, set by [bot], as the bridges do for DMs)."""
    data = portrait(key)
    if data is None:
        return
    query = f"?user_id={q(user.id)}" if user.as_user else ""
    req = urllib.request.Request(f"{BASE_URL}/_matrix/media/v3/upload{query}", data=data, method="POST")
    req.add_header("Content-Type", "image/jpeg")
    req.add_header("Authorization", f"Bearer {user.token}")
    with urllib.request.urlopen(req, timeout=30) as resp:
        mxc = json.loads(resp.read())["content_uri"]
    user.call("PUT", f"/_matrix/client/v3/profile/{q(user.id)}/avatar_url", {"avatar_url": mxc})
    if room and bot:
        bot.state(room, "m.room.avatar", {"url": mxc})


def dm(server, network, key, name, history, read=False):
    """A bridged DM with the person's picture on them and the room."""
    room, ghost = bridged_chat(server, network, key, name, history, read=read)
    set_picture(ghost, key, room, server.bridge_user(f"{network}bot"))
    return room, ghost


def favourite(server, room):
    tester = server.tester
    tester.call("PUT", f"/_matrix/client/v3/user/{q(tester.id)}/rooms/{q(room)}/tags/m.favourite", {"order": 0.5})


def group_chat(server, network, name, lines):
    """A bridged group: the bridge bot makes it, ghosts post [lines] of (ghost id, display name, text, ts)."""
    bot = server.bridge_user(f"{network}bot", f"{network} bridge bot")
    ghosts = {gid: server.bridge_user(f"{network}_{gid}", display) for gid, display, _, _ in lines}
    room = bot.create_room(name=name, invite=[server.tester.id, *(g.id for g in ghosts.values())])
    for gid, ghost in ghosts.items():
        ghost.join(room)
        if gid in PORTRAITS:
            set_picture(ghost, gid)
    server.tester.join(room)
    for gid, _, text, ts in lines:
        ghosts[gid].send(room, text, ts=ts)
    return room


def seed(server):
    """A believable inbox across the networks: pinned chats, read and unread ones, groups, and one conversation
    (FEATURED) with replies and a reaction for the chat screen."""
    now = scenarios.now_ms()
    tester = server.tester

    mum, _ = dm(server, "whatsapp", "mum", "Mum", [("Call me when you land x", now - 5 * HOUR)], read=True)
    dev, _ = dm(server, "telegram", "dev", "Dev Patel", [("pushed the fix, can you test?", now - 40 * MINUTE)])
    favourite(server, mum)
    favourite(server, dev)

    dm(server, "signal", "jonas", "Jonas Weber", [("Sounds good, Thursday then", now - 2 * HOUR)], read=True)
    group_chat(server, "telegram", "Weekend hikers", [
        ("lena", "Lena", "Forecast says sun on Saturday ☀️", now - 3 * HOUR),
        ("tom", "Tom", "I'll bring the stove", now - 25 * MINUTE),
    ])
    dm(server, "instagram", "priya", "Priya Shah", [("haha that reel 😂", now - 55 * MINUTE)])
    dm(server, "gmessages", "alex", "Alex Chen", [("Your parcel is at the front desk", now - 4 * HOUR)], read=True)
    dm(server, "meta", "sam", "Sam Ortiz", [("Are you coming tomorrow?", now - 6 * HOUR)], read=True)
    group_chat(server, "discord", "Design crew", [
        ("noor", "Noor", "new mockups are in figma", now - 26 * HOUR),
    ])
    dm(server, "linkedin", "ellie", "Ellie Park", [("Thanks for connecting!", now - 30 * HOUR)], read=True)
    dm(server, "whatsapp", "omar", "Omar Haddad", [("👍", now - 50 * HOUR)], read=True)

    # The featured conversation, sent live (in order) so it's the newest chat.
    set_picture(tester, "tester")
    room, mia = dm(server, "whatsapp", "mia", FEATURED, [("Did you see Jess's photos from Lisbon?", None)])
    tester.send(room, "Yes!! Those tiles 😍")
    mia.send(room, "We have to go in spring")
    tester.send(room, "I'm in. Flights look cheap in April")
    mia.send(room, "Hey! Are we still on for dinner tomorrow?")
    tester.send(room, "Yes! 7pm at Lucia's?")
    mia.send(room, "Perfect 🙌")
    ask = mia.send(room, "Can you book a table for four? Sam's coming too")
    reply = tester.send(room, None, content={
        "msgtype": "m.text", "body": "Booked ✅ window table, under my name",
        "m.relates_to": {"m.in_reply_to": {"event_id": ask}},
    })
    mia.send(room, None, event_type="m.reaction",
             content={"m.relates_to": {"rel_type": "m.annotation", "event_id": reply, "key": "❤️"}})
    mia.send(room, "You're the best. See you there!")
    return room, mia


MESSY = "Bartholomew Featherstonehaugh-Cholmondeley"
MESSY_LAST = "See you on Saturday then"


def seed_messy(server):
    """Awkward data: what real chats have and the tidy ones above don't."""
    now = scenarios.now_ms()
    tester = server.tester
    unread, _ = dm(server, "telegram", "arabic", "عبد الرحمن بن محمد الهاشمي",
                   [("مرحبا، هل نلتقي غدا في المقهى بعد العمل؟", now - 10 * MINUTE)])
    favourite(server, unread)
    pinned, _ = dm(server, "signal", "longpin", "Wolfeschlegelsteinhausenbergerdorff", [("ok", now - 8 * MINUTE)])
    favourite(server, pinned)
    group_chat(server, "whatsapp", "🏡 Neighbourhood Watch, Bins, Parking and Lost Cats (Elm Street, odd numbers only) 🐈",
               [("bulk", "Konstantinos Papadopoulos-Anagnostopoulos", f"Has anyone seen my cat? Day {i}", now - 6 * MINUTE)
                for i in range(1, 131)])
    dm(server, "gmessages", "number", "+61 2 5550 1234 (Maybe: Dr. Aleksandra Wiśniewska)",
       [("https://example.com/a/very/long/link/without/any/spaces/that/does/not/fit?session=0123456789abcdef0123456789",
         now - 5 * MINUTE)])
    dm(server, "discord", "emoji", "🦄🌈✨💖🔥🎉👑🦋🌸⭐️", [("😂" * 30, now - 4 * MINUTE)], read=True)
    group_chat(server, "linkedin", "x", [("one", "Q", ".", now - 3 * MINUTE)])

    room, person = dm(server, "whatsapp", "messy", MESSY, [("Did the photos arrive?", None)])
    tester.send(room, "Donaudampfschifffahrtselektrizitätenhauptbetriebswerkbauunterbeamtengesellschaft" * 2)
    long_text = person.send(room, "A long one, sorry. " + "The caterer needs the numbers by Friday and nobody has answered. " * 5)
    tester.send(room, None, content={"msgtype": "m.text", "body": "k",
                                     "m.relates_to": {"m.in_reply_to": {"event_id": long_text}}})
    person.send(room, "هل يمكنك إرسال العنوان مرة أخرى من فضلك؟ 123 Elm Street")
    liked = person.send(room, "Vote!")
    for i, key in enumerate(["👍", "❤️", "😂", "😮", "😢", "🙏", "🔥", "🎉", "👀", "💯"]):
        (tester if i % 2 else person).send(room, None, event_type="m.reaction", content={
            "m.relates_to": {"rel_type": "m.annotation", "event_id": liked, "key": key}})
    failed = tester.send(room, "This one doesn't get through")
    server.bridge_user("whatsappbot").send(room, None, content={
        "msgtype": "m.notice", "body": "⚠️ Your message was not bridged: the server said no",
        "m.relates_to": {"m.in_reply_to": {"event_id": failed}}})
    person.send(room, MESSY_LAST)
    return room, person


def send_photo(server, room, user):
    """A photo in [room], for the media viewer's shot."""
    data = portrait("mia")
    if data is None:
        return False
    query = f"?user_id={q(user.id)}" if user.as_user else ""
    req = urllib.request.Request(f"{BASE_URL}/_matrix/media/v3/upload{query}", data=data, method="POST")
    req.add_header("Content-Type", "image/jpeg")
    req.add_header("Authorization", f"Bearer {user.token}")
    with urllib.request.urlopen(req, timeout=30) as resp:
        mxc = json.loads(resp.read())["content_uri"]
    user.send(room, None, content={"msgtype": "m.image", "body": "lisbon.jpg", "url": mxc,
                                   "info": {"mimetype": "image/jpeg", "w": 128, "h": 128, "size": len(data)}})
    return True


def set_theme(dark):
    device.shell("cmd", "uimode", "night", "yes" if dark else "no")
    time.sleep(3)


def demo_status_bar():
    """A fixed status bar (clock, full battery and signal, no notification icons), so rounds compare cleanly."""
    device.shell("settings", "put", "global", "sysui_demo_allowed", "1")

    def demo(*extra):
        device.shell("am", "broadcast", "-a", "com.android.systemui.demo", *extra, check=False)
    demo("-e", "command", "enter")
    demo("-e", "command", "clock", "-e", "hhmm", "0941")
    demo("-e", "command", "battery", "-e", "level", "100", "-e", "plugged", "false")
    demo("-e", "command", "network", "-e", "wifi", "show", "-e", "level", "4")
    demo("-e", "command", "network", "-e", "mobile", "show", "-e", "level", "4", "-e", "datatype", "none")
    demo("-e", "command", "notifications", "-e", "visible", "false")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True, help="where the six PNGs go")
    parser.add_argument("--logs", type=Path, default=Path("build/omnia-ui-shots"), help="Maestro and emulator logs")
    parser.add_argument("--tablet", action="store_true", help="the two-pane layout, on a tablet-sized window; alone, only that")
    parser.add_argument("--large-text", action="store_true", help="with --messy: only the larger text size")
    parser.add_argument("--no-keyboard", action="store_true", help="a device without a physical keyboard (photos open differently)")
    parser.add_argument("--messy", action="store_true", help="only awkward data, at two text sizes")
    parser.add_argument("--dark", action="store_true", help="only the dark screens, settings-dark.png included")
    args = parser.parse_args()

    out, logs = args.out.resolve(), args.logs.resolve()
    out.mkdir(parents=True, exist_ok=True)
    logs.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="omnia-ui-shots-") as tmp:
        server = Synapse(Path(tmp) / "synapse")
        emulator = device.Emulator(logs, keyboard=not args.no_keyboard)
        ok = False
        try:
            print("Starting Synapse and the emulator…", flush=True)
            server.start()
            emulator.start()
            emulator.install(args.apk.resolve())
            ctx = scenarios.Context(server, emulator, logs)
            print("Signing in and seeding…", flush=True)
            ctx.sign_in()
            if args.messy:
                messy_room, messy_person = seed_messy(server)
            else:
                featured_room, featured_person = seed(server)
            demo_status_bar()

            def tablet_shots():
                kind = "tablet-touch" if args.no_keyboard else "tablet"
                device.shell("wm", "size", "2560x1600")
                device.shell("wm", "density", "320")
                ctx.flow("ui_inbox", name=FEATURED)
                shot(f"{kind}-inbox")
                ctx.flow("open_chat", name=FEATURED)
                ctx.flow("wait_text", text="You're the best. See you there!")
                shot(f"{kind}-chat")
                if send_photo(server, featured_room, featured_person):
                    ctx.flow("ui_open_photo")
                    shot(f"{kind}-photo")
                    device.shell("input", "keyevent", "KEYCODE_BACK")
                    shot(f"{kind}-photo-closed")
                device.shell("wm", "size", "1080x2400")
                device.shell("wm", "density", "420")
                shot(f"{kind}-folded")

            def shot(name):
                time.sleep(2)
                emulator.screenshot(out / f"{name}.png")
                print(f"  {out / (name + '.png')}", flush=True)

            # Opening the profile menu (a popup window) crashes the emulator's GPU emulation now and then (swiftshader,
            # "DisplaySurfaceGlContextHelper context was preempted"; most runs on 2026-11-13 after the message menu's
            # blur or a second opening). So it's opened at most once, before the message menu.
            if args.messy:
                set_theme(True)
                for size, prefix in [("1.0", "messy"), ("1.5", "messy-large")][1 if args.large_text else 0:]:
                    device.shell("settings", "put", "system", "font_scale", size)
                    time.sleep(3)
                    ctx.flow("ui_inbox", name=MESSY)
                    shot(f"{prefix}-inbox")
                    ctx.flow("ui_chat_menu", name=MESSY)
                    shot(f"{prefix}-chatmenu")
                    ctx.flow("open_chat", name=MESSY)
                    ctx.flow("wait_text", text=MESSY_LAST)
                    shot(f"{prefix}-chat")
                    device.shell("input", "swipe", "540", "700", "540", "1500", "400")
                    shot(f"{prefix}-chat-up")
                    if args.tablet:
                        device.shell("wm", "size", "2560x1600")
                        device.shell("wm", "density", "320")
                        shot(f"{prefix}-tablet")
                        if size == "1.5" and send_photo(server, messy_room, messy_person):
                            # The chat was left scrolled up: back at its end the photo shows.
                            ctx.flow("open_chat", name=MESSY)
                            ctx.flow("ui_open_photo")
                            shot(f"{prefix}-tablet-photo")
                            device.shell("input", "keyevent", "KEYCODE_BACK")
                            shot(f"{prefix}-tablet-photo-closed")
                        device.shell("wm", "size", "1080x2400")
                        device.shell("wm", "density", "420")
                    ctx.flow("ui_settings")
                    shot(f"{prefix}-settings")
                ok = True
                return 0
            if args.tablet and not args.dark:
                set_theme(True)
                tablet_shots()
                ok = True
                return 0
            if args.dark:
                set_theme(True)
                ctx.flow("ui_inbox", name=FEATURED)
                shot("inbox-dark")
                ctx.flow("ui_chat_menu", name=FEATURED)
                shot("chatmenu-dark")
                ctx.flow("ui_settings")
                shot("settings-dark")
                ctx.flow("open_chat", name=FEATURED)
                ctx.flow("wait_text", text="You're the best. See you there!")
                shot("chat-dark")
                ctx.flow("ui_message_menu", text="Perfect.*")
                shot("menu-dark")
                if args.tablet:
                    tablet_shots()
                ok = True
                return 0
            set_theme(False)
            ctx.flow("ui_inbox", name=FEATURED)
            shot("inbox-light")
            ctx.flow("ui_settings")
            shot("settings-light")
            set_theme(True)
            ctx.flow("ui_inbox", name=FEATURED)
            shot("inbox-dark")
            for dark in (False, True):
                set_theme(dark)
                ctx.flow("open_chat", name=FEATURED)
                ctx.flow("wait_text", text="You're the best. See you there!")
                shot(f"chat-{'dark' if dark else 'light'}")
            ctx.flow("ui_message_menu", text="Perfect.*")
            shot("menu-dark")
            ok = True
        except Exception:  # noqa: BLE001
            traceback.print_exc()
            emulator.screenshot(logs / "failure.png")
            print(f"FAILED; logs and failure.png in {logs}", flush=True)
        finally:
            emulator.stop()
            server.stop()
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
