---
trigger: glob
globs: "app/src/main/java/com/music/bitchord/playback/**/*.kt, app/src/main/java/com/music/bitchord/wear/**/*.kt, shared/**/*.kt"
---
# Architecture, State & Playback Rules

- **State & Structured Concurrency:** Expose read-only `StateFlow<T>` (`asStateFlow()`); keep `MutableStateFlow` private and mutate atomically via `.update { ... }`. Never use `GlobalScope` or swallow `CancellationException` in `catch (e: Exception)`. Use explicit dispatchers (`IO` for disk/network/USB, `Default` for DSP/sorting/bitmaps), bound fan-out, cancel obsolete jobs, use `distinctUntilChanged()`, and guard late results by active account, route, or playback identity.
- **ANR & Main-Thread Hygiene:** Never block the main thread on disk, network, or heavy sorting (consult `anr-audit-and-fix` when triaging freezes).
- **Scalable Boundaries & Anti-Duplication:** Search `:shared`, `:sharedUi`, and `:app` before writing new helpers (Rule of 2: extract shared logic instead of copying). Keep `:shared` `commonMain` free of `android.*`/Compose APIs; split files crossing ~400–500 lines or mixing unrelated layers.
- **Playback Units & Paths:** Keep Direct Source Stream and Seamless Quality Upgrade distinct; preserve user queue, Play/Shuffle intent, manual order, and paused state; retire old players before loading replacements. Put new playback behavior in its owning unit ([PLAYBACK-ARCHITECTURE.md](../../docs/PLAYBACK-ARCHITECTURE.md)), enforced by `PlaybackArchitectureTest`.
- **Bit-Perfect & Volume Safety:** Report verified audio paths separately (Built-in DAP Hi-Res, Android 14+ USB, Direct USB). Start DACs at saved level or 40% fallback; non-bit-perfect Android outputs follow Android media volume. Never show internal error codes in DAC copy.
- **Settings, Wear & Add-ons:** Seed new-install-only defaults via `prefs.all.isEmpty()` at the start of `AppSettings.init()` before migrations. Keep `wearos/protocol/WearProtocol.kt` in sync between `:app` and `:wearos`. Keep YouTube watch-history intact for upgrades while isolating Local playback on-device, and preserve `q`-only add-on compatibility.
- **Contract-First Multi-File Edit Order:** For features spanning modules, update in order: (1) `:shared` models/settings + `:sharedUi` contracts (`PlayerHost`, `PlayerState`), (2) `:app`/`:tv` implementations & callers, (3) all 20 `strings.xml` catalogs + unit tests.

## Core Ownership Map (Single Source of Truth)
| Subsystem | Primary Owners |
| :--- | :--- |
| **Settings & Backup Prefs** | `app/.../data/settings/AppSettings.kt` (`exportPrefs()` / `importPrefs()` / `DEVICE_LOCAL`) |
| **Player Cross-Module Contract** | `sharedUi/.../ui/player/PlayerHost.kt`, `PlayerState.kt` ↔ `app/.../ui/player/AndroidPlayerHost.kt` |
| **Playback Routing & USB DAC** | `app/.../playback/output/OutputCoordinator.kt` → `OutputRouter.kt` → `bitperfect/BitPerfectOutput.kt`, `usb/UsbdacSessionHost.kt` |
| **Audio Sources & Auth** | `app/.../data/sources/SourceRegistry.kt`, `SourceResolver.kt`, `auth/AuthStore.kt` |
| **Local Artwork Negative Cache** | `app/.../data/LocalArtworkDecoder.kt` ↔ `LocalArtworkNegativeCache.kt` (`revision` `StateFlow`) ↔ `LocalArtwork.kt` |
| **Queue Persistence & Isolation** | `app/.../playback/queue/QueueStore.kt`, `SessionQueue.kt` (`LOCAL_ONLY` vs `ONLINE_AND_LOCAL`) |

> Part of the ReChord docs: see the [Documentation Map](../../AGENTS.md#documentation-map).
