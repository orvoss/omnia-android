# AGENTS.md — omnia-android

> **Repo:** `orvoss/omnia-android` — Android client for omnia (Jetpack Compose + `matrix-rust-sdk`), forked from `element-hq/element-x-android`.

See [CLAUDE.md](CLAUDE.md) for omnia-specific architecture, build setup, CI, and feature notes.

---

## Code Conventions

### Code Style

- Style enforced by `.editorconfig` and ktlint (`./gradlew ktlintFormat`).
- Hard wrap at 160 chars.

### PII & Logging

- Use **Timber** for logging. Never use `android.util.Log`.
- **Never log secrets, passwords, keys, or user content** (e.g. message bodies).
- Matrix IDs (User IDs, Room IDs, Event IDs) are safe to log.

### Strings

- Put omnia strings in `libraries/omnia/src/main/res/values/strings.xml` (`omnia_` prefix).
- Put overrides of upstream strings in `app/src/main/res/values/omnia_strings.xml`.
- **Never edit `localazy.xml`** — keep upstream files untouched so upstream merges stay clean.
- Use numbered placeholders (`%1$s`, `%2$d`).

### Previews

- Create previews for main states using `@PreviewsDayNight`, `PreviewParameterProvider`, and `ElementPreview { ... }`.
- Never attempt to record Paparazzi screenshots locally (Git LFS objects are not checked out).

---

## Project Structure

### Build System

Common Gradle tasks:
- Build: `./gradlew :app:assembleGplayDebug -Pomnia.abis=arm64-v8a`
- Omnia unit tests: `./gradlew :libraries:omnia:testDebugUnitTest :features:enterprise:impl-foss:testDebugUnitTest`
- Format: `./gradlew ktlintFormat`

### Gradle Modules

- `libraries/omnia`: core omnia logic, stores, models, and UI helpers.
- `appicon/omnia`: omnia launcher icon resources.
- `features/<name>/{api,impl,test}`: feature modules following the 3-module structure.

---

## Architecture: Appyx + Molecule + Metro

- **Navigation**: [Appyx](https://bumble-tech.github.io/appyx/) (`FooNode.kt`, `@ContributesNode(...)`).
- **Presenters**: [Molecule](https://github.com/cashapp/molecule) `@Composable` functions (`FooPresenter.kt`) producing immutable `FooState` from `FooEvent`.
- **UI**: Stateless Composables (`FooView.kt`) using tokens from `libraries/compound/` (`ElementTheme.colors.*`, `ElementTheme.typography.*`, `CompoundIcons.*`).
- **DI**: [Metro](https://zacsweers.github.io/metro/) (`@Inject`, `@AssistedInject`, `@ContributesBinding(AppScope::class)`).
- **Matrix SDK**: Wrapped in `libraries/matrix/` so `matrix-rust-sdk` types don't leak into UI modules.
