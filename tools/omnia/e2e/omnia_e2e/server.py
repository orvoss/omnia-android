"""A throwaway local Synapse for omnia's emulator tests, with a fake-bridge appservice.

Never talks to omnia's real server: it listens on 127.0.0.1 only, has no federation listener and is named `omnia.test`.
The emulator reaches it at 10.0.2.2 (its host's loopback).
"""

import hashlib
import hmac
import json
import os
import secrets
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

SERVER_NAME = "omnia.test"
PORT = 18008
BASE_URL = f"http://127.0.0.1:{PORT}"
# What the app is built with (-Pomnia.e2eHomeserver): the emulator's view of the same server.
APP_HOMESERVER = f"{SERVER_NAME} http://10.0.2.2:{PORT}"

TESTER = "tester"
TESTER_PASSWORD = "omnia-e2e-password"

# Localparts of the fake bridges' users, the same shapes omnia's bridges use (OmniaNetwork: `<bridge>bot`, `<bridge>_<id>`).
BRIDGES = ["whatsapp", "signal", "telegram", "gmessages", "instagram", "meta", "discord", "linkedin"]

CACHE = Path(os.environ.get("OMNIA_E2E_CACHE", Path.home() / ".cache" / "omnia-e2e"))
SYNAPSE_VERSION = "matrix-synapse==1.164.1"


class MatrixError(Exception):
    def __init__(self, status, body):
        super().__init__(f"HTTP {status}: {body}")
        self.status = status
        self.body = body


def request(method, path, token=None, body=None, query=None):
    url = BASE_URL + path
    if query:
        url += "?" + urllib.parse.urlencode(query)
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        raise MatrixError(e.code, e.read().decode(errors="replace")) from None


def q(value):
    return urllib.parse.quote(value, safe="")


class Synapse:
    def __init__(self, workdir: Path):
        self.dir = workdir
        self.proc = None
        self.as_token = secrets.token_hex(16)
        self.shared_secret = secrets.token_hex(16)
        self.tester = None
        self.named = {}

    # --- lifecycle ---

    def venv_python(self):
        venv = CACHE / "synapse-venv"
        python = venv / "bin" / "python"
        marker = venv / ".installed"
        if not marker.exists() or marker.read_text() != SYNAPSE_VERSION:
            shutil.rmtree(venv, ignore_errors=True)
            subprocess.run([sys.executable, "-m", "venv", str(venv)], check=True)
            subprocess.run([str(python), "-m", "pip", "install", "-q", SYNAPSE_VERSION], check=True)
            marker.write_text(SYNAPSE_VERSION)
        return python

    def write_config(self):
        self.dir.mkdir(parents=True, exist_ok=True)
        registration = {
            "id": "omnia-e2e-bridges",
            "url": None,
            "as_token": self.as_token,
            "hs_token": secrets.token_hex(16),
            "sender_localpart": "e2ebridges",
            "rate_limited": False,
            "namespaces": {
                "users": [{
                    "exclusive": True,
                    "regex": "@(" + "|".join(BRIDGES) + r")(bot|_.+):" + SERVER_NAME.replace(".", r"\."),
                }],
                "rooms": [],
                "aliases": [],
            },
        }
        (self.dir / "bridges.yaml").write_text(json.dumps(registration))
        unlimited = {"per_second": 1000, "burst_count": 1000}
        config = {
            "server_name": SERVER_NAME,
            "public_baseurl": f"http://10.0.2.2:{PORT}/",
            "pid_file": str(self.dir / "homeserver.pid"),
            "listeners": [{
                "port": PORT,
                "bind_addresses": ["127.0.0.1"],
                "type": "http",
                "tls": False,
                "x_forwarded": False,
                "resources": [{"names": ["client"], "compress": False}],
            }],
            "database": {"name": "sqlite3", "args": {"database": str(self.dir / "homeserver.db")}},
            "media_store_path": str(self.dir / "media"),
            "signing_key_path": str(self.dir / "signing.key"),
            "log_config": str(self.dir / "log.yaml"),
            "registration_shared_secret": self.shared_secret,
            "enable_registration": False,
            "report_stats": False,
            "trusted_key_servers": [],
            "suppress_key_server_warning": True,
            "app_service_config_files": [str(self.dir / "bridges.yaml")],
            # Like omnia's server (omnia-server `server-features-setup`): send later on the server (MSC4140) and deleted
            # messages kept and readable by the admin (MSC2815).
            "max_event_delay_duration": "7d",
            "redaction_retention_period": None,
            "experimental_features": {"msc2815_enabled": True},
            "rc_message": unlimited,
            "rc_login": {"address": unlimited, "account": unlimited, "failed_attempts": unlimited},
            "rc_joins": {"local": unlimited, "remote": unlimited},
            "rc_invites": {"per_room": unlimited, "per_user": unlimited, "per_issuer": unlimited},
            "rc_registration": unlimited,
            "rc_delayed_event_mgmt": unlimited,
            "rc_room_creation": unlimited,
        }
        (self.dir / "homeserver.yaml").write_text(json.dumps(config))
        (self.dir / "log.yaml").write_text(json.dumps({
            "version": 1,
            "formatters": {"f": {"format": "%(asctime)s %(levelname)s %(name)s %(message)s"}},
            "handlers": {"file": {"class": "logging.FileHandler", "formatter": "f", "filename": str(self.dir / "synapse.log")}},
            "root": {"level": "INFO", "handlers": ["file"]},
            "disable_existing_loggers": False,
        }))

    def start(self):
        python = self.venv_python()
        self.write_config()
        config = str(self.dir / "homeserver.yaml")
        subprocess.run([str(python), "-m", "synapse.app.homeserver", "-c", config, "--generate-keys"], check=True,
                       stdout=subprocess.DEVNULL)
        self.proc = subprocess.Popen([str(python), "-m", "synapse.app.homeserver", "-c", config],
                                     stdout=open(self.dir / "synapse.out", "w"), stderr=subprocess.STDOUT)
        deadline = time.time() + 90
        while time.time() < deadline:
            if self.proc.poll() is not None:
                raise RuntimeError(f"Synapse exited; see {self.dir / 'synapse.out'}")
            try:
                request("GET", "/_matrix/client/versions")
                break
            except (urllib.error.URLError, ConnectionError, MatrixError):
                time.sleep(1)
        else:
            raise RuntimeError("Synapse didn't start")
        self.tester = self.register(TESTER, TESTER_PASSWORD, admin=True)

    def stop(self):
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()
            try:
                self.proc.wait(20)
            except subprocess.TimeoutExpired:
                self.proc.kill()

    # --- users ---

    def register(self, localpart, password, admin=False):
        nonce = request("GET", "/_synapse/admin/v1/register")["nonce"]
        mac = hmac.new(self.shared_secret.encode(), digestmod=hashlib.sha1)
        mac.update(b"\x00".join([nonce.encode(), localpart.encode(), password.encode(), b"admin" if admin else b"notadmin"]))
        result = request("POST", "/_synapse/admin/v1/register", body={
            "nonce": nonce, "username": localpart, "password": password, "admin": admin, "mac": mac.hexdigest(),
        })
        return User(result["user_id"], result["access_token"])

    def bridge_user(self, localpart, displayname=None):
        """A fake bridge user (a bot or a ghost), acting through the appservice."""
        user = User(f"@{localpart}:{SERVER_NAME}", self.as_token, as_user=True)
        try:
            request("POST", "/_matrix/client/v3/register", token=self.as_token,
                    body={"type": "m.login.application_service", "username": localpart})
        except MatrixError as e:
            if "M_USER_IN_USE" not in e.body:
                raise
        # Once per user: Synapse copies a profile change into every room the user is in.
        if displayname and self.named.get(user.id) != displayname:
            user.call("PUT", f"/_matrix/client/v3/profile/{q(user.id)}/displayname", {"displayname": displayname})
            self.named[user.id] = displayname
        return user


class User:
    def __init__(self, user_id, token, as_user=False):
        self.id = user_id
        self.token = token
        self.as_user = as_user
        self.txn = 0

    def call(self, method, path, body=None, ts=None, query=None):
        query = dict(query or {})
        if self.as_user:
            query["user_id"] = self.id
            if ts is not None:
                # Appservices may set an event's timestamp (bridges do, for backfilled history).
                query["ts"] = str(ts)
        return request(method, path, token=self.token, body=body, query=query)

    def _txn(self):
        self.txn += 1
        return f"e2e{time.time_ns()}.{self.txn}"

    def create_room(self, name=None, invite=(), direct=False, preset="private_chat"):
        body = {"preset": preset, "invite": list(invite), "is_direct": direct}
        if name:
            body["name"] = name
        return self.call("POST", "/_matrix/client/v3/createRoom", body)["room_id"]

    def join(self, room_id):
        self.call("POST", f"/_matrix/client/v3/join/{q(room_id)}", {})

    def send(self, room_id, text, ts=None, event_type="m.room.message", content=None):
        content = content or {"msgtype": "m.text", "body": text}
        return self.call("PUT", f"/_matrix/client/v3/rooms/{q(room_id)}/send/{event_type}/{self._txn()}", content,
                         ts=ts)["event_id"]

    def state(self, room_id, event_type, content, state_key="", ts=None):
        return self.call("PUT", f"/_matrix/client/v3/rooms/{q(room_id)}/state/{event_type}/{q(state_key)}", content,
                         ts=ts)["event_id"]

    def redact(self, room_id, event_id):
        return self.call("PUT", f"/_matrix/client/v3/rooms/{q(room_id)}/redact/{q(event_id)}/{self._txn()}", {})

    def read_up_to(self, room_id, event_id):
        """Marks [room_id] read up to [event_id] (a read receipt and the fully read marker)."""
        self.call("POST", f"/_matrix/client/v3/rooms/{q(room_id)}/read_markers",
                  {"m.read": event_id, "m.fully_read": event_id})

    def set_account_data(self, event_type, content):
        self.call("PUT", f"/_matrix/client/v3/user/{q(self.id)}/account_data/{event_type}", content)

    def messages(self, room_id, limit=20):
        return self.call("GET", f"/_matrix/client/v3/rooms/{q(room_id)}/messages",
                         query={"dir": "b", "limit": str(limit)})["chunk"]

    def delayed_events(self):
        return self.call("GET", "/_matrix/client/unstable/org.matrix.msc4140/delayed_events")["delayed_events"]


def bridged_chat(server: Synapse, network, ghost_id, name, history=(), read=False):
    """A bridged DM like the mautrix bridges make: the bridge bot creates it, invites the tester and its ghost, and the
    ghost speaks. [history] is a list of (text, ts) sent by the ghost; [read] marks it read by the tester. Returns
    (room ID, ghost user)."""
    bot = server.bridge_user(f"{network}bot", f"{network} bridge bot")
    ghost = server.bridge_user(f"{network}_{ghost_id}", name)
    room = bot.create_room(name=name, invite=[server.tester.id, ghost.id])
    ghost.join(room)
    server.tester.join(room)
    last = None
    for text, ts in history:
        last = ghost.send(room, text, ts=ts)
    if read and last:
        server.tester.read_up_to(room, last)
    return room, ghost


def many_bridged_chats(server: Synapse, count, workers=4, prefix="bulk", unread_fraction=1.0):
    """[count] bridged DMs spread over the networks, with one message each at past times (newest first in creation
    order, so Synapse's own order is the reverse of omnia's). For the chat list benchmark (bench.py). Only about
    [unread_fraction] of them (spread evenly) are left unread; the rest are marked read."""
    from concurrent.futures import ThreadPoolExecutor
    now = int(time.time() * 1000)

    for network in BRIDGES:
        server.bridge_user(f"{network}bot", f"{network} bridge bot")

    def one(i):
        network = BRIDGES[i % len(BRIDGES)]
        for attempt in range(5):
            try:
                room, _ = bridged_chat(server, network, f"{prefix}{i}", f"{prefix.title()} {i:04d}",
                                       [(f"message {i}", now - (i + 1) * 60_000)],
                                       read=int((i + 1) * unread_fraction) == int(i * unread_fraction))
                return room
            except MatrixError as e:  # SQLite's "database is locked" under parallel writes
                if e.status < 500 or attempt == 4:
                    raise
                time.sleep(1 + attempt)

    with ThreadPoolExecutor(workers) as pool:
        return list(pool.map(one, range(count)))
