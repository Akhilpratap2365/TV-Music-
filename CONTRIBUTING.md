# Contributing to ReChord

ReChord is a fork of BitChord. See the [ReChord engineering standards](docs/RECHORD-STANDARDS.md) for coding, UI, playback, and release guidance, [docs/UPSTREAM-SYNC-POLICY.md](docs/UPSTREAM-SYNC-POLICY.md) for intentionally omitted upstream features and precedence rules, and [AGENTS.md](AGENTS.md) for agent instructions.

## Proposing Contributions
- Substantial features, refactors, or UI redesigns should normally be discussed before implementation. Open an issue on GitHub to outline your proposal.
- Straightforward bug fixes, documentation improvements, or minor corrections can be submitted directly as a Pull Request.

## Branch and Pull Request Workflow
Always check the repository for the current active version or development branch before starting work.

Use the branch agreed for the task. New feature or fix branches usually start from `develop`. Coordinate branch creation or switches with the maintainer. Approved changes move through `develop` before `main`, with releases run when authorized.

When contributing:
- Fork the repository and create a descriptive branch (e.g., `fix/streaming-buffer`, `docs/translation-guide`). Never include `BitChord` / `bitchord` in branch names, commit messages, or PR titles — name them strictly after the ReChord feature or fix.
- Keep pull requests focused on a single change or bug fix. Avoid mixing unrelated refactors, cosmetic tweaks, or mass reformatting with functional changes.
- Keep your branch reasonably synchronized with the target base branch.
- Provide a clear PR description explaining what was changed and why.
- Include relevant testing and validation details with your PR.
- Address review feedback promptly and keep discussions focused on technical merits.

## Development Setup
The project requires the following tools:
- **JDK**: Java Development Kit 17 (Eclipse Temurin 17 recommended).
- **Android SDK**: `compileSdk = 37`, `targetSdk = 36`, `minSdk = 26`.
- **C/C++ NDK & CMake**: CMake 3.22.1+ and Android NDK (for native audio DSP components configured under `app/src/main/cpp`).
- **Listen Together Backend (Optional)**: Go 1.27.0 or later if developing or testing the party server (`backend/`).

## Build and Test Commands
Run Gradle commands from the repository root.

Build:
```bash
./gradlew assembleDevDebug
```

Windows:
```powershell
.\gradlew.bat assembleDevDebug
```

Tests:
```bash
./gradlew testDevDebugUnitTest
```

Windows:
```powershell
.\gradlew.bat testDevDebugUnitTest
```

Run a specific test:
```bash
./gradlew testDevDebugUnitTest --tests "com.music.bitchord.playback.audio.DirectAudioStreamingRegressionTest"
```

## Code Quality
- Follow idiomatic Kotlin and Jetpack Compose conventions.
- Maintain the project's existing architecture and separation of concerns (UI, domain logic, playback services, and data repositories).
- Write unit tests for new logic, fixes, and edge cases.
- Contributors should run relevant tests, must not introduce new failures, and should document known pre-existing failures when applicable.
- Keep diffs focused and minimal. Avoid unnecessary third-party dependencies.

## Architecture Budgets & Pre-PR Guardrails
Automated unit tests enforce structural budgets in CI so core screens and services stay maintainable and avoid ART verification issues:
- **File line budgets:** `MainActivity.kt <= 700`, `SettingsSheet.kt <= 850`, `DetailScreen.kt <= 1,700`, `MainViewModel.kt <= 2,900` (`AppModularizationArchitectureTest`), and `PlaybackService.kt <= 2,550` (`PlaybackArchitectureTest`). Extract new behavior into sibling helpers or delegates instead of growing these files.
- **DEX register budget:** Every method in `com.music.bitchord.*` must stay at `<= 240` registers (`DexRegisterBudgetTest`). Avoid adding new local state, lambdas, or `collectAsStateWithLifecycle()` calls directly inside giant composables (`NowPlayingScreen`, `DetailScreen`, `SettingsSheet`).
- **Localization parity:** Any new or renamed key in `app/src/main/res/values/strings.xml` must be added to all 20 `app/src/main/res/values*/strings.xml` catalogs (`LocaleStringsTest`).
- **Where code lives:** See the **Core Ownership Map** in [.agents/rules/architecture-state.md](.agents/rules/architecture-state.md) and the **UI Ownership Map** in [.agents/rules/ui-compose.md](.agents/rules/ui-compose.md) for the single source of truth of major subsystems.

## Audio Changes and Telemetry
For audio changes: application telemetry must not be presented as proof of physical hardware behavior unless that hardware behavior was actually verified.

Distinguish clearly between source metadata, decoder format, internal DSP format, AudioTrack output, AudioFlinger/HAL state, advertised device capability, and external physical endpoint behavior.

## Review Process
All pull requests require review and approval by repository maintainers before merging. Maintainers review changes for correctness, architecture fit, and maintainability.

## Dependencies and Licensing
ReChord and its upstream project BitChord are licensed under the **GNU General Public License v3.0 (GPLv3)**.

All contributed code and dependencies must be strictly compatible with GPLv3. Avoid introducing external dependencies unless strictly necessary; any new dependency must be evaluated for necessity, binary size, and license compliance.

> Project rules and the full doc index: see [AGENTS.md](AGENTS.md#documentation-map).
