#!/usr/bin/env python3
"""omnia's emulator tests: the chat list order, merged chats, notifications, send later and deleted messages, end to end.

Starts a throwaway local Synapse (`omnia.test`, fake bridge users through an appservice) and a fresh emulator (AVD
`omnia-e2e`), installs the test build, signs in with the test account and runs each scenario: Python seeds the server,
Maestro drives the app (`flows/`), Python checks the server and the notifications. Never uses omnia's real server or the
owner's account.

The APK must be the test build: `./gradlew :app:assembleGplayDebug "-Pomnia.e2eHomeserver=omnia.test http://10.0.2.2:18008"`
(app/build/outputs/apk/gplay/debug/app-gplay-x86_64-debug.apk). See README.md.
"""

import argparse
import sys
import tempfile
import time
import traceback
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from omnia_e2e import device, scenarios  # noqa: E402
from omnia_e2e.server import Synapse  # noqa: E402


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--out", type=Path, default=Path("build/omnia-e2e"), help="logs, screenshots and Maestro output")
    parser.add_argument("--only", action="append", help="run only these scenarios (repeatable)")
    parser.add_argument("--hold", action="store_true", help="after signing in, keep the server and emulator up until ^C")
    args = parser.parse_args()

    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    selected = [s for s in scenarios.ALL if not args.only or s.__name__ in args.only]
    with tempfile.TemporaryDirectory(prefix="omnia-e2e-") as tmp:
        server = Synapse(Path(tmp) / "synapse")
        emulator = device.Emulator(out)
        results = {}
        try:
            print("Starting Synapse and the emulator…", flush=True)
            server.start()
            emulator.start()
            emulator.install(args.apk.resolve())
            ctx = scenarios.Context(server, emulator, out)
            if not args.hold:
                print("Signing in…", flush=True)
                ctx.sign_in()
            else:
                print(f"Ready: {server.tester.id} on {device.SERIAL}. ^C to stop.", flush=True)
                while True:
                    time.sleep(60)
            for scenario in selected:
                name = scenario.__name__
                print(f"• {name}…", flush=True)
                try:
                    scenario(ctx)
                    results[name] = None
                    print("  passed", flush=True)
                except Exception as e:  # noqa: BLE001 - every failure is reported, then the next scenario runs
                    results[name] = e
                    emulator.screenshot(out / f"{name}-failure.png")
                    traceback.print_exc()
                    print(f"  FAILED: {e}", flush=True)
                    ctx.reset()
        except KeyboardInterrupt:
            pass
        finally:
            emulator.screenshot(out / "last.png")
            try:
                device.adb("logcat", "-d", "-v", "time", check=False)
                (out / "logcat.txt").write_text(device.adb("logcat", "-d", "-v", "time", check=False) or "")
            except Exception:  # noqa: BLE001
                pass
            emulator.stop()
            server.stop()
            for log in ("synapse.log", "synapse.out"):
                src = Path(tmp) / "synapse" / log
                if src.exists():
                    (out / log).write_bytes(src.read_bytes())
    failed = [n for n, e in results.items() if e is not None]
    print(f"\n{len(results) - len(failed)}/{len(results)} scenarios passed" + (f"; failed: {', '.join(failed)}" if failed else ""))
    return 1 if failed or not results and not args.hold else 0


if __name__ == "__main__":
    sys.exit(main())
