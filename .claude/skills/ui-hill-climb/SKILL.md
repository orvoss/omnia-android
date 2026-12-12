---
name: ui-hill-climb
description: Improve omnia's Android UI with a hill-climbing loop. Screenshot omnia's main screens on the e2e emulator (seeded throwaway server), have a blind jury of Claude subagents (Sonnet first, Opus as a gate) score them side by side against reference chat apps in 7 design categories, fix the top findings, and repeat until every judge clears the target. Use when asked to improve, polish or redesign omnia's UI, make it "look better than <app>", get a design score up, or run a "UI hill climb" / "design council".
---

# UI hill climb for omnia

Adapted from [umitaltintas/ui-hill-climb](https://github.com/umitaltintas/ui-hill-climb) (MIT, `LICENSE` here) for
omnia-android: screenshots come from the e2e emulator setup (`tools/omnia/e2e/ui_shots.py`) instead of Playwright.

Design quality can be made measurable: independent judges score screenshots **side by side with reference apps**,
the most-repeated problems get fixed, repeat. A model looking at one design alone says "looks fine"; next to
competitors the scores become realistic.

`<skill>` below is `.claude/skills/ui-hill-climb`.

## 0. Setup

Work in `.ui-climb/` at the project root (git-ignored through `.git/info/exclude`, so it isn't in the repo's
`.gitignore` diff against upstream). If `.ui-climb/scores.md` exists, read it and resume from the last round.

```
.ui-climb/
  config.md            # target, references, constraints (owner's choices)
  refs/<app>/*.png     # reference apps' screenshots, from the owner's phone (collected once, never changed)
  baseline/*.png       # round 0: before any change
  round-N/ours/*.png   # each round
  round-N/judge/       # anonymized copy (the only thing judges see)
  round-N/map.txt      # letter -> real name (NEVER show to judges)
  scores.md            # per-round scores, findings ledger, change log
```

Defaults (the owner's choices, 2026-11-13; `config.md` overrides them):

| Setting | Value |
|---|---|
| Target | Every active judge scores every category ≥ 9.0 **and** omnia's average beats every reference |
| Screens | 6 shots: `inbox-light`, `inbox-dark`, `chat-light`, `chat-dark`, `menu-dark` (long-press message menu), `settings-light` |
| References | Telegram, WhatsApp, Beeper: the same 6 shots each, from a phone, in `refs/<app>/` with the same file names |
| Direction | Open redesign: judges may move omnia away from the Beeper look |
| Round limit | 6 rounds; if the average rises < +0.2 for 2 rounds in a row, stop and ask |

Constraints that outrank any judge finding:
- Nothing stops working: every omnia feature in CLAUDE.md's "Omnia changes to upstream" keeps working.
- "omnia" stays lowercase in the UI. Omnia strings go in `libraries/omnia/.../strings.xml`.
- Keep the diff against upstream small: change tokens and shared components through `// Omnia:` hooks (e.g.
  `OmniaColors.kt`, `ColorAliases`, `OmniaFont.kt`, `RoomSummaryRow`, `MessageEventBubble`), not by rewriting upstream
  files. Update CLAUDE.md's list when a hook moves or is added.
- Colours and chat style settings (`OmniaAppearance`, chat themes, VS Code themes) must still apply on top of any new
  default look.

## 1. Screenshots

Build the e2e test APK (x86_64 only), then capture:

```bash
./gradlew :app:assembleGplayDebug "-Pomnia.e2eHomeserver=omnia.test http://10.0.2.2:18008" -Pomnia.abis=x86_64
python3 tools/omnia/e2e/ui_shots.py \
  --apk app/build/outputs/apk/gplay/debug/app-gplay-x86_64-debug.apk --out .ui-climb/round-N/ours
```

Give the Bash tool long timeouts (build up to 40 min, shots ~10 min), or run them in the background. `ui_shots.py`
starts a throwaway Synapse and the `omnia-e2e` AVD (wiped every run), signs in, seeds the same
chats every time (`seed()`), fixes the status bar (demo mode) and drives Maestro flows (`flows/ui_*.yaml`). If a flow
fails, its log and `failure.png` are in `build/omnia-ui-shots/`. Round 0 goes to `.ui-climb/baseline/` too.

`.ui-climb/config.md` overrides the defaults here. Since 2026-11-14 it asks for dark screens of the clean layout only:
run `ui_shots.py --dark --clean` into `round-N/ours` (4 shots, Settings included) and skip the second run below.

Otherwise both omnia layouts are judged each round: the default run into `round-N/ours`, then `--clean` into
`round-N/variant-clean` (the round script includes `variant-*` folders); copy `ours/settings-light.png` there, as
`--clean` doesn't shoot Settings (the same in both). The emulator's GPU emulation sometimes crashes ("Device ... is
unreachable" in a flow's log): run the capture again, up to twice.

**Look at the six PNGs yourself before judging.** Fix anything plainly broken (clipped text, a wrong screen, a
dialog in the way) first; don't spend a jury round on it.

Cost rule: 6 images per product, never more.

## 2. Anonymize

```bash
<skill>/scripts/prepare_round.sh .ui-climb N
```

Copies `ours`, `baseline` and every `refs/*` folder into random letters (`A`, `B`, …) and writes `round-N/map.txt`.
Letters are reshuffled every round, so judges don't know which product is omnia or what changed.

## 3. Jury (tiered for cost)

Judges are **fresh subagents every round** (Agent tool, `subagent_type: "general-purpose"`, `run_in_background:
false`; same-tier judges in parallel in one message). Never continue an old judge. Use `references/judge-prompt.md`,
filling in `{JUDGE_DIR}` (absolute path to `round-N/judge`) and `{LENS}`.

**Never** tell judges the target, the round number, which letter is omnia, or that anything changed.

1. **Every round:** 3 × `model: "sonnet"`, lens "seasoned product designer", in parallel; average their scores per
   product. One judge's noise was ±0.5 (the unchanged baseline scored 6.9, then 7.4), more than a round's fixes
   (owner, 2026-11-13). Count a finding as shared when 2 of the 3 raise it.
2. **Once Sonnet clears the target:** + 1 × `model: "opus"`, lens "exacting senior design lead".
3. **Final confirmation (optional):** + 1 × `model: "sonnet"`, lens "accessibility and readability specialist".

If a judge drops below target, the next round runs only that judge and the tiers below it. The target is met when all
active judges in the same round clear it. Don't use Haiku for scoring.

## 4. Merge results

Map letters back through `map.txt` and append to `scores.md`:

```markdown
## Round N — <date>
| Judge | Product | Hierarchy | Typography | Color/Contrast | Spacing/Layout | Consistency | Icons/Visuals | Interaction | Avg |
|---|---|---|---|---|---|---|---|---|---|
| sonnet | omnia | … |
| sonnet | baseline | … |
| sonnet | telegram | … |

Shared findings (≥2 judges or high severity): …
Changes made this round: …
```

A judge that gives no score, errors or times out is `no score`; never invent one, and say so if a model can't be
reached. Keep a **findings ledger** in `scores.md`: `id | finding | severity | status (fixed / declined: <reason> /
open)`. Judges never see it.

Scores are noisy: watch the trend and the **gap** between omnia and the references, not one round's number.

## 5. Fix

Pick the **3–7 highest-impact findings** for omnia: first those raised by several judges or across categories, then
system-level fixes (tokens: colour, radius, spacing, type scale; shared components) over one-screen patches, then
consistency.

- Constraints above outrank findings. Judges push everything toward grey; keep colour and personality.
- Evaluate each finding yourself; decline out-of-scope ones (new features, new screens) with a one-line reason.
- After the round's changes, run the affected modules' unit tests through `./gradlew` (e.g.
  `:features:home:impl:testDebugUnitTest`, `:features:messages:impl:testDebugUnitTest`) and fix them.
  Screenshot tests can't run (no LFS), so update previews but don't record.
- One local commit per round (`UI climb round N: <summary>`), no AI attribution. Don't push each round (each push is
  a CI build); push once at the end, after the owner has seen the result.
- Revert any change that lowered scores for two rounds.

Then go back to step 1 with `round-N+1`.

## 6. Finish

Stop when the target is met, the round limit is hit, or progress plateaus. Report:
- Score trend table (round × judge average, references included)
- Before/after: show `baseline/` and the latest `round-N/ours/` images side by side
- The changes made, and the top 3 remaining objections
- Rounds run and judge calls (Opus counted separately)
- If the round limit was hit, say plainly that the target wasn't reached

Then update CLAUDE.md (and KNOWN_GAPS.md if needed) for the changed hooks, and push.
