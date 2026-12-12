#!/usr/bin/env python3
"""Chat list benchmark: signs the test build in on a local server with --rooms bridged chats, then measures the app's
CPU time (user + system) from a cold start until --seconds later, three times. Prints the median. See README.md."""

import argparse
import statistics
import sys
import tempfile
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from omnia_e2e import device, scenarios  # noqa: E402
from omnia_e2e.server import BRIDGES, Synapse, many_bridged_chats  # noqa: E402


def cpu_seconds():
    pid = device.shell("pidof", device.PACKAGE, check=False).strip().split()
    if not pid:
        return None
    fields = device.shell("cat", f"/proc/{pid[0]}/stat").rsplit(")", 1)[1].split()
    ticks = int(device.shell("getconf", "CLK_TCK", check=False).strip() or 100)
    return (int(fields[11]) + int(fields[12])) / ticks


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--rooms", type=int, default=1500)
    parser.add_argument("--seconds", type=int, default=45)
    parser.add_argument("--runs", type=int, default=3)
    parser.add_argument("--profile", action="store_true", help="also profile one cold start with simpleperf")
    parser.add_argument("--room-map", action="store_true",
                        help="write omnia's room map (app.omnia.rooms) like omnia-server's status "
                             "service, which turns on the room window (the inbox loads a page at a time)")
    parser.add_argument("--unread-fraction", type=float, default=1.0,
                        help="leave about this share of the chats unread (the rest are marked read); the room window "
                             "always loads unread chats, so 1.0 makes it load them all")
    parser.add_argument("--hold", action="store_true", help="after the first sync, keep everything up until ^C")
    parser.add_argument("--out", type=Path, default=Path("build/omnia-bench"))
    args = parser.parse_args()
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="omnia-bench-") as tmp:
        server = Synapse(Path(tmp) / "synapse")
        emulator = device.Emulator(out)
        try:
            server.start()
            t = time.time()
            rooms = many_bridged_chats(server, args.rooms, unread_fraction=args.unread_fraction)
            if args.room_map:
                # Chat i's message is (i + 1) minutes old (many_bridged_chats); networks cycle through BRIDGES.
                now = int(time.time() * 1000)
                server.tester.set_account_data("app.omnia.rooms", {"version": 1, "rooms": {
                    room: {"n": BRIDGES[i % len(BRIDGES)], "t": now - (i + 1) * 60_000} for i, room in enumerate(rooms)}})
            print(f"seeded {args.rooms} chats ({args.unread_fraction:.0%} unread) in {time.time() - t:.0f} s", flush=True)
            emulator.start()
            emulator.install(args.apk.resolve())
            ctx = scenarios.Context(server, emulator, out)
            ctx.sign_in()
            # The first sync of every chat takes minutes; the newest (Bulk 0000) is synced last, as Synapse's order is
            # the reverse of omnia's.
            t = time.time()
            for attempt in range(20):
                try:
                    ctx.flow("wait_text", text="Bulk 0000")
                    break
                except AssertionError:
                    if attempt == 19:
                        raise
            print(f"first sync showed the newest chat after {time.time() - t:.0f} s", flush=True)
            time.sleep(30)  # let the first full sync settle and be stored
            if args.hold:
                print(f"Ready on {device.SERIAL}. ^C to stop.", flush=True)
                while True:
                    time.sleep(60)
            samples = []
            for _ in range(args.runs):
                device.shell("am", "force-stop", device.PACKAGE)
                time.sleep(3)
                device.shell("am", "start", "-n", f"{device.PACKAGE}/io.element.android.x.MainActivity")
                start = time.time()
                time.sleep(args.seconds)
                cpu = cpu_seconds()
                samples.append(cpu)
                print(f"cpu {cpu:.1f} s in the first {time.time() - start:.0f} s", flush=True)
            if args.profile:
                device.shell("am", "force-stop", device.PACKAGE)
                time.sleep(3)
                device.shell("am", "start", "-n", f"{device.PACKAGE}/io.element.android.x.MainActivity")
                time.sleep(1)
                pid = device.shell("pidof", device.PACKAGE).strip().split()[0]
                device.adb("shell", f"simpleperf record -p {pid} --duration 30 -o /data/local/tmp/perf.data -f 500",
                           timeout=120, check=False)
                for sort in ("dso", "comm", "symbol"):
                    report = device.adb("shell", f"simpleperf report -i /data/local/tmp/perf.data --sort {sort} -n",
                                        timeout=300, check=False)
                    (out / f"profile-{sort}.txt").write_text(report or "")
            emulator.screenshot(out / "bench.png")
            room_map = "room map" if args.room_map else "no room map"
            print(f"median cpu: {statistics.median(samples):.1f} s ({args.rooms} chats, {room_map})")
        except KeyboardInterrupt:
            pass
        finally:
            emulator.stop()
            server.stop()


if __name__ == "__main__":
    main()
