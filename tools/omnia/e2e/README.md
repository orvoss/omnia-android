# omnia's emulator tests

End-to-end tests of what unit tests can't reach: the chat list order, merged chats, notifications, send later and
deleted messages. Run locally against a throwaway Synapse container.

They never touch omnia's server or the owner's account:

- **Server:** a throwaway Synapse (`omnia_e2e/server.py`, a venv in `~/.cache/omnia-e2e`), named `omnia.test`, on
  `127.0.0.1:18008` with SQLite and no federation, set up like omnia's (MSC4140 delayed events, deleted content kept and
  readable by the admin). A fake-bridge appservice owns `@<bridge>bot` and `@<bridge>_<id>`, the shapes omnia's bridges
  use, so chats look bridged (badges, networks) and can be given past timestamps.
- **App:** the test build, `-Pomnia.e2eHomeserver="omnia.test http://10.0.2.2:18008"`, offers only that server
  (`OmniaServer` in `libraries/omnia`) and enables `OmniaE2ePushReceiver`, through which the runner hands the app a push
  the way Firebase would (only adb's shell may send it). Shipped builds never set the property.
- **Emulator:** its own AVD, `omnia-e2e` (Android 35, created on first use), wiped on every run, with its own adb server
  (port 5047) so other emulators aren't disturbed.
- **Driving:** [Maestro](https://maestro.mobile.dev) 2.12 (downloaded into the cache), one small flow per step in
  `flows/`; Python seeds the server between flows and checks the server and `dumpsys notification`.

## Running

```shell
./gradlew :app:assembleGplayDebug "-Pomnia.e2eHomeserver=omnia.test http://10.0.2.2:18008"
python3 tools/omnia/e2e/run.py --apk app/build/outputs/apk/gplay/debug/app-gplay-x86_64-debug.apk
```

`--only <scenario>` (repeatable) runs some of them; `--hold` skips signing in and keeps the server and emulator up for
writing flows. Output (Maestro logs, screenshots of failures, logcat, Synapse's log) goes to `build/omnia-e2e`.

The emulator takes ~4 GB of RAM.
Needs KVM, JDK 21 (`JAVA_HOME`) and `ANDROID_HOME` with the emulator and `system-images;android-35;google_apis;x86_64`.

## Benchmark

```shell
python3 tools/omnia/e2e/bench.py --apk app/build/outputs/apk/gplay/debug/app-gplay-x86_64-debug.apk --rooms 1500
```

Seeds `--rooms` bridged chats (one message each) on the local server, signs in, waits for the first sync, then cold
starts the app `--runs` times and prints the median CPU time (user + system) of its first `--seconds`. `--profile` also
records one cold start with simpleperf (`profile-*.txt` in `--out`); `--hold` keeps everything up after the first sync.
`--room-map` writes omnia's room map first, as omnia-server's status service does, which turns the room window on (the
inbox then loads a page at a time); compare runs with and without it.
`--unread-fraction` (default 1) leaves only that share of the chats unread; the window always loads unread chats, so
use e.g. 0.1 to test paging.
Seeding 1500 chats takes several minutes and the first sync longer. Same requirements as the tests.

## Writing scenarios

A scenario is a function in `omnia_e2e/scenarios.py` (listed in `ALL`); it starts on the chat list. Use unique chat names:
scenarios share one account. `set_omnia_data` writes omnia's account data and pokes the app like omnia-server's status
service does. Maestro quirks: `rightOf`/`below` compare one axis only, so a ✕ in one row of several can't be picked; and
it only looks for devices through the adb server on 5037 (T3's device hub's), so `device.maestro` connects it to the
emulator's adbd directly (`--host`/`--port`, and no `--device`, which makes it look the serial up on 5037 again).
