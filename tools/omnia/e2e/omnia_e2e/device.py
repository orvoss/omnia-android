"""The emulator the tests run on: its own AVD (`omnia-e2e`), wiped on every run. Never touches other AVDs, which may be
signed in to the owner's real account."""

import os
import shlex
import shutil
import subprocess
import time
import urllib.request
import zipfile
from pathlib import Path

from .server import CACHE

SDK = Path(os.environ.get("ANDROID_HOME", Path.home() / "android-sdk"))
ADB = str(SDK / "platform-tools" / "adb")
AVD = "omnia-e2e"
SYSTEM_IMAGE = "system-images;android-35;google_apis;x86_64"
# Its own adb server, which only looks for this emulator (ADB_LOCAL_TRANSPORT_MAX_PORT): the shared one (5037) also
# sees T3's device hub's emulators, whose offline entries make Maestro lose the device, and restarting it stops theirs.
PORT = 5554
SERIAL = f"emulator-{PORT}"
ADB_ENV = dict(os.environ, ANDROID_ADB_SERVER_PORT="5047", ADB_LOCAL_TRANSPORT_MAX_PORT=str(PORT + 1))
PACKAGE = "com.orvos.omnia.debug"
MAESTRO_URL = "https://github.com/mobile-dev-inc/maestro/releases/download/cli-2.12.0/maestro.zip"


def adb(*args, check=True, capture=True, timeout=120):
    # The emulator's adbd drops now and then for a few seconds ("device offline", twice on 2026-12-29): wait and go on.
    # Only when adb couldn't reach it, so a command never runs twice.
    for attempt in range(4):
        result = subprocess.run([ADB, "-s", SERIAL, *args], check=False, timeout=timeout,
                                capture_output=capture, text=True, env=ADB_ENV)
        unreachable = capture and any(e in result.stderr for e in ("error: device offline", f"error: device '{SERIAL}' not found"))
        if not unreachable or attempt == 3:
            break
        subprocess.run([ADB, "reconnect", "offline"], check=False, capture_output=True, env=ADB_ENV)
        time.sleep(5)
    if check:
        result.check_returncode()
    return result.stdout if capture else None


def shell(*args, check=True):
    # adb runs these through the device's shell: quote them (event IDs start with "$", room IDs with "!").
    return adb("shell", " ".join(shlex.quote(a) for a in args), check=check)


class Emulator:
    def __init__(self, logdir: Path, keyboard=True):
        self.logdir = logdir
        self.keyboard = keyboard
        self.proc = None

    def ensure_avd(self):
        if (Path.home() / ".android" / "avd" / f"{AVD}.avd").exists():
            return
        avdmanager = SDK / "cmdline-tools" / "latest" / "bin" / "avdmanager"
        subprocess.run([str(avdmanager), "create", "avd", "-n", AVD, "-k", SYSTEM_IMAGE, "-d", "pixel_7", "--force"],
                       input="no\n", text=True, check=True)
        config = Path.home() / ".android" / "avd" / f"{AVD}.avd" / "config.ini"
        with config.open("a") as f:
            f.write("hw.ramSize=2048\nhw.keyboard=yes\ndisk.dataPartition.size=6G\n")

    def start(self):
        self.ensure_avd()
        # With a physical keyboard the app opens photos as screens, without one over the chat.
        config = Path.home() / ".android" / "avd" / f"{AVD}.avd" / "config.ini"
        lines = [line for line in config.read_text().splitlines() if line.split("=")[0].strip() != "hw.keyboard"]
        config.write_text("\n".join([*lines, f"hw.keyboard={'yes' if self.keyboard else 'no'}"]) + "\n")
        self.logdir.mkdir(parents=True, exist_ok=True)
        self.proc = subprocess.Popen(
            [str(SDK / "emulator" / "emulator"), "-avd", AVD, "-port", str(PORT), "-no-window", "-no-audio",
             "-no-boot-anim", "-no-snapshot", "-wipe-data", "-gpu", "swiftshader_indirect", "-memory", "2048"],
            stdout=open(self.logdir / "emulator.log", "w"), stderr=subprocess.STDOUT, env=ADB_ENV)
        subprocess.run([ADB, "start-server"], check=True, env=ADB_ENV)
        subprocess.run([ADB, "-s", SERIAL, "wait-for-device"], check=True, timeout=300, env=ADB_ENV)
        deadline = time.time() + 300
        while time.time() < deadline:
            if self.proc.poll() is not None:
                raise RuntimeError(f"The emulator exited; see {self.logdir / 'emulator.log'}")
            if shell("getprop", "sys.boot_completed", check=False).strip() == "1":
                break
            time.sleep(3)
        else:
            raise RuntimeError("The emulator didn't boot")
        # Boot completes before the emulator's Wi-Fi is up: signing in straight away failed with "Network is
        # unreachable" (2026-11-05). Wait for a route to the host (10.0.2.2), where the test Synapse listens.
        deadline = time.time() + 120
        while "10.0.2.2" not in (shell("ip", "route", "get", "10.0.2.2", check=False) or ""):
            if time.time() > deadline:
                raise RuntimeError("The emulator's network didn't come up")
            time.sleep(2)
        # Fewer moving parts for the UI tests.
        for setting in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            shell("settings", "put", "global", setting, "0")
        shell("settings", "put", "secure", "show_ime_with_hard_keyboard", "0")

    def stop(self):
        if self.proc and self.proc.poll() is None:
            subprocess.run([ADB, "-s", SERIAL, "emu", "kill"], check=False, capture_output=True, env=ADB_ENV)
            try:
                self.proc.wait(60)
            except subprocess.TimeoutExpired:
                self.proc.kill()
        subprocess.run([ADB, "kill-server"], check=False, capture_output=True, env=ADB_ENV)

    def install(self, apk: Path):
        adb("install", "-r", "-g", str(apk), timeout=300)
        shell("pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS", check=False)

    def push(self, user_id, room_id, event_id):
        """Hands the app a push for [event_id], as Firebase would (OmniaE2ePushReceiver; test build only)."""
        shell("am", "broadcast", "-n", f"{PACKAGE}/io.element.android.libraries.push.impl.omnia.OmniaE2ePushReceiver",
              "--es", "session", user_id, "--es", "room", room_id, "--es", "event", event_id)

    def notifications(self):
        """The app's posted notifications, each the text of its `dumpsys notification` record (channel, title, text,
        messages)."""
        dump = shell("dumpsys", "notification", "--noredact")
        records, current = [], None
        for line in dump.splitlines():
            stripped = line.strip()
            if stripped.startswith("NotificationRecord("):
                current = [stripped] if f"pkg={PACKAGE}" in stripped else None
                if current is not None:
                    records.append(current)
            elif current is not None:
                current.append(stripped)
        return ["\n".join(r) for r in records]

    def screenshot(self, path: Path):
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open("wb") as f:
            subprocess.run([ADB, "-s", SERIAL, "exec-out", "screencap", "-p"], stdout=f, check=False, env=ADB_ENV)


def maestro_binary():
    home = CACHE / "maestro"
    binary = home / "maestro" / "bin" / "maestro"
    if not binary.exists():
        shutil.rmtree(home, ignore_errors=True)
        home.mkdir(parents=True)
        archive = home / "maestro.zip"
        urllib.request.urlretrieve(MAESTRO_URL, archive)
        with zipfile.ZipFile(archive) as z:
            z.extractall(home)
        binary.chmod(0o755)
    return binary


def maestro(flow: Path, outdir: Path, env: dict):
    """Runs one Maestro flow on the test emulator. Returns True if it passed."""
    # Maestro (dadb) only asks the adb server on 5037 (T3's device hub's), never ours, so it never finds this emulator
    # ("Device emulator-5554 was requested, but it is not connected"). --host/--port talk to the emulator's adbd
    # (PORT + 1) directly; no --device, which makes Maestro look the serial up on 5037 anyway.
    args = [str(maestro_binary()), "--host", "localhost", "--port", str(PORT + 1),
            "test", str(flow), "--test-output-dir", str(outdir)]
    for key, value in env.items():
        args += ["-e", f"{key}={value}"]
    environ = dict(ADB_ENV, MAESTRO_CLI_NO_ANALYTICS="1", MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED="true",
                   PATH=f"{SDK / 'platform-tools'}:{os.environ['PATH']}")
    log_path = outdir / f"{flow.stem}.log"
    # Maestro's own connection to adbd sometimes drops mid-session ("DeviceUnreachableException ... Connection lost",
    # 3 of 16 sessions on 2026-11-05, with the emulator fine). Run the flow once more then, after the device is back;
    # the first attempt's log is kept next to it.
    for attempt in range(2):
        with log_path.open("w") as log:
            result = subprocess.run(args, env=environ, stdout=log, stderr=subprocess.STDOUT, cwd=flow.parent)
        if result.returncode == 0 or attempt or "DeviceUnreachableException" not in log_path.read_text(errors="replace"):
            return result.returncode == 0
        log_path.rename(log_path.with_suffix(".unreachable.log"))
        subprocess.run([ADB, "-s", SERIAL, "wait-for-device"], check=False, timeout=120, env=ADB_ENV)
        time.sleep(3)
