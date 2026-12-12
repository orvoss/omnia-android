"""The scenarios. Each seeds the local server, drives the app with a Maestro flow and checks what it can from outside."""

import time
from pathlib import Path

from . import device
from .server import TESTER, TESTER_PASSWORD, MatrixError, Synapse, bridged_chat, q

FLOWS = Path(__file__).resolve().parent.parent / "flows"


class Context:
    def __init__(self, server: Synapse, emulator: device.Emulator, out: Path):
        self.server = server
        self.emulator = emulator
        self.out = out

    def flow(self, flow_name, **env):
        env = {"APP_ID": device.PACKAGE, **{k.upper(): v for k, v in env.items()}}
        if not device.maestro(FLOWS / f"{flow_name}.yaml", self.out, env):
            raise AssertionError(f"Maestro flow {flow_name} failed; see {self.out / (flow_name + '.log')}")

    def sign_in(self):
        self.flow("sign_in", username=TESTER, password=TESTER_PASSWORD)

    def reset(self):
        """Back to the chat list after a failure, so the next scenario starts from there."""
        device.shell("am", "start", "-n", f"{device.PACKAGE}/io.element.android.x.MainActivity", check=False)
        time.sleep(2)


def wait_until(check, timeout=30, what="condition"):
    deadline = time.time() + timeout
    while time.time() < deadline:
        value = check()
        if value:
            return value
        time.sleep(1)
    raise AssertionError(f"Timed out waiting for {what}")



HOUR = 3600_000


def now_ms():
    return int(time.time() * 1000)


def poke(ctx, account_data_type):
    """What omnia-server's status service does after changing omnia's account data: tells the user's devices which store
    to re-read (to-device `app.omnia.account_data`)."""
    tester = ctx.server.tester
    tester.call("PUT", f"/_matrix/client/v3/sendToDevice/app.omnia.account_data/{tester._txn()}",
                {"messages": {tester.id: {"*": {"type": account_data_type}}}})


def set_omnia_data(ctx, name, content):
    account_data_type = f"app.omnia.{name}"
    ctx.server.tester.set_account_data(account_data_type, content)
    poke(ctx, account_data_type)


def chat_list_order(ctx: Context):
    """Chats are ordered by their latest message; joins, room changes and member changes don't move them."""
    server, now = ctx.server, now_ms()
    # Made in the reverse order of their last messages, so the server's own order (latest activity) is the opposite.
    carol_room, carol = bridged_chat(server, "signal", "carol", "Carol Signal", [("carol message", now - 1 * HOUR)])
    bob_room, _ = bridged_chat(server, "telegram", "bob", "Bob Telegram", [("bob message", now - 2 * HOUR)])
    alice_room, alice = bridged_chat(server, "whatsapp", "alice", "Alice WhatsApp", [("alice message", now - 3 * HOUR)])
    server.bridge_user("telegrambot").state(bob_room, "m.room.topic", {"topic": "bridge housekeeping"})
    ctx.flow("chat_order", first="Carol Signal", second="Bob Telegram", third="Alice WhatsApp")

    alice.send(alice_room, "alice again")
    # A profile change after Alice's message: Carol's chat has the newest event but not the newest message.
    carol.state(carol_room, "m.room.member", {"membership": "join", "displayname": "Carol S"}, state_key=carol.id)
    ctx.flow("chat_order", first="Alice WhatsApp", second="Carol Signal", third="Bob Telegram")


def merged_chats(ctx: Context):
    """Two chats merged in omnia's account data show as one, with both rooms' messages, and a message sent from it goes
    to one of its rooms."""
    server, now = ctx.server, now_ms()
    whatsapp_room, _ = bridged_chat(server, "whatsapp", "dana", "Dana WhatsApp", [("dana on whatsapp", now - 120_000)])
    signal_room, _ = bridged_chat(server, "signal", "dana", "Dana Signal", [("dana on signal", now - 60_000)])
    set_omnia_data(ctx, "merged_chats", {"chats": [{"rooms": [whatsapp_room, signal_room]}]})
    ctx.flow("chat_hidden", shown="Dana WhatsApp", gone="Dana Signal")
    ctx.flow("open_chat", name="Dana WhatsApp")
    ctx.flow("wait_text", text="dana on whatsapp")
    ctx.flow("wait_text", text="dana on signal")
    ctx.flow("send_text", text="hello merged dana")

    def landed():
        found = [room for room in (whatsapp_room, signal_room)
                 if any(e.get("content", {}).get("body") == "hello merged dana" for e in server.tester.messages(room))]
        return found or None
    rooms = wait_until(landed, what="the merged chat's message on the server")
    assert len(rooms) == 1, f"sent to {len(rooms)} rooms"


def notifications(ctx: Context):
    """A bridged message notifies on its network's channel with the network's name; a hidden chat doesn't notify."""
    server = ctx.server
    erin_room, erin = bridged_chat(server, "whatsapp", "erin", "Erin WhatsApp", [("erin says hi", now_ms() - 60_000)])
    henry_room, henry = bridged_chat(server, "telegram", "henry", "Henry Hidden", [("henry was here", now_ms() - 60_000)])
    set_omnia_data(ctx, "hidden", {"rooms": [henry_room], "folders": []})
    ctx.flow("chat_hidden", shown="Erin WhatsApp", gone="Henry Hidden")
    ctx.flow("home")

    quiet = henry.send(henry_room, "henry should stay quiet")
    ctx.emulator.push(server.tester.id, henry_room, quiet)
    loud = erin.send(erin_room, "ping from erin")
    ctx.emulator.push(server.tester.id, erin_room, loud)

    def erin_notification():
        return next((n for n in ctx.emulator.notifications() if "ping from erin" in n), None)
    notification = wait_until(erin_notification, timeout=60, what="Erin's notification")
    assert "omnia_network_whatsapp" in notification, f"not on WhatsApp's channel:\n{notification}"
    assert "WhatsApp" in notification
    # Pushes are handled in order, and Henry's came first.
    time.sleep(5)
    assert not any("henry should stay quiet" in n for n in ctx.emulator.notifications()), "the hidden chat notified"


def send_later(ctx: Context):
    """"Send later" in an unencrypted chat hands the message to the server (MSC4140), which sends it when due; a
    cancelled one is gone from the server."""
    server = ctx.server
    room, _ = bridged_chat(server, "signal", "gus", "Gus Signal", [("gus here", now_ms() - 60_000)])
    tester = server.tester
    ctx.flow("open_chat", name="Gus Signal")

    def delayed(text):
        return next((d for d in tester.delayed_events()
                     if d["room_id"] == room and d["content"].get("body") == text), None)
    # Cancelled while it's the only one scheduled (Maestro can't pick a ✕ by its row).
    ctx.flow("send_later", text="never mind this one")
    wait_until(lambda: delayed("never mind this one"), what="the first delayed event")
    ctx.flow("cancel_send_later", text="never mind this one")
    wait_until(lambda: delayed("never mind this one") is None, what="the cancelled delayed event to go")

    ctx.flow("send_later", text="see you in an hour")
    event = wait_until(lambda: delayed("see you in an hour"), what="the delayed event")
    assert abs(event["delay"] - HOUR) < 120_000, f"delay {event['delay']} ms"

    # Time passes: the server sends it now.
    delay_id = q(event["delay_id"])
    try:
        tester.call("POST", f"/_matrix/client/unstable/org.matrix.msc4140/delayed_events/{delay_id}/send", {})
    except MatrixError:
        tester.call("POST", f"/_matrix/client/unstable/org.matrix.msc4140/delayed_events/{delay_id}", {"action": "send"})
    ctx.flow("wait_text", text="see you in an hour")


def deleted_messages(ctx: Context):
    """A message deleted after the app showed it stays, marked "Deleted"; so does one deleted before the app ever saw
    it (read back from the server). Deleted messages only show with the chat menu's toggle on (else "Message removed")."""
    server = ctx.server
    fay_room, fay = bridged_chat(server, "whatsapp", "fay", "Fay WhatsApp", [("fay here", now_ms() - 60_000)])
    ctx.flow("open_chat", name="Fay WhatsApp")
    ctx.flow("show_deleted")
    secret = fay.send(fay_room, "keep this secret")
    ctx.flow("wait_text", text="keep this secret")
    time.sleep(3)
    fay.redact(fay_room, secret)
    ctx.flow("assert_deleted", text="keep this secret")

    gil_room, gil = bridged_chat(server, "telegram", "gil", "Gil Telegram", [("gil here", now_ms() - 60_000)])
    unseen = gil.send(gil_room, "gone before you looked")
    gil.redact(gil_room, unseen)
    ctx.flow("open_chat", name="Gil Telegram")
    ctx.flow("assert_deleted", text="gone before you looked")


ALL = [chat_list_order, merged_chats, notifications, send_later, deleted_messages]
