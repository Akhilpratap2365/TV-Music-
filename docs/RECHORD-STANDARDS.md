# ReChord Engineering & Coding Standards

Canonical coding, architecture, UI, playback, and release guide. For upstream syncs, also follow [UPSTREAM-SYNC-POLICY.md](UPSTREAM-SYNC-POLICY.md).

## 1. Core Architecture, Scalability & Anti-Duplication (Kotlin 2.3)

- **Investigate First:** Trace real entry points, state owners, callers, and recovery paths before editing; separate confirmed facts from hypotheses.
- **Search-Before-Write & Rule of 2:** Search `:shared`, `:sharedUi`, and `:app` before writing any helper, parser, normalizer, comparator, or UI component. On a 2nd use, extract one shared contract—never copy-paste.
- **Clean Module Boundaries:** Keep `:shared` `commonMain` free of `android.*`/Compose/JVM APIs (`jvmSharedMain` holds Ktor/serialization/resolvers), `:sharedUi` for CMP UI, and `:app`/`:tv`/`:wearos` as thin shells. Keep domain logic, parsers, reducers, and comparators pure and fast to JVM-test.
- **Single Write Owner & Full-Pipeline Ownership:** One write owner per store, cache, or queue centralizes mutations and invalidation. Align **Producer → Cache/Schema → Writer → Consumer** symmetrically so legacy fallbacks never snap back.
- **Prevent Duplicate Calls (Singleflight & Idempotency):** Coalesce concurrent identical network/disk/resolver fetches by key (in-flight `Deferred` map) so N callers trigger 1 fetch. Use `distinctUntilChanged()` and skip no-op writes/triggers.
- **Compute Once & Avoid `O(n²)`:** Derive sorted/filtered/indexed projections once on state change (`combine`/`mapLatest`/`derivedStateOf` on `Dispatchers.Default`), never in composables or loops. Index large libraries in `Map`/`Set` by `videoId` instead of repeated `list.find`/`any`.
- **File-Size Split & Guardrail Tests:** Split files crossing ~400–500 lines or mixing 2+ layers before adding features. Enforce structural rules via fast JVM tests (`PlaybackArchitectureTest`, `DexRegisterBudgetTest`, `LocaleStringsTest`).
- **UDF, Structured Concurrency & Fail-Closed Types:** Expose read-only `StateFlow<T>` (`asStateFlow()`), mutate private `MutableStateFlow` via atomic `.update { }`. No `GlobalScope`; **never swallow `CancellationException`** in `catch (e: Exception)`. Use explicit dispatchers (`Main.immediate`, `IO`, `Default`), bounded worker pools (no unbounded `map { async }`), cancel obsolete jobs, and guard late results by account/route/playback identity. Return `sealed interface` or explicit `null` on failure; avoid `!!`; validate external/binary bounds; own cache schema versions in the format's parser/model.

## 2. Music Player Architecture & Media3 / Audio DSP

- **Service-Owned Playback:** `PlaybackService` (`MediaLibraryService`) owns the audio lifecycle, dual ExoPlayers (`active` + `spare` for gapless, crossfade, AutoMix, Seamless Quality Upgrade), and `MediaSession`. Phone UI, TV, Wear OS, Android Auto, and Widgets stay thin controllers.
- **Single-Responsibility Playback Units:** Place playback logic in its owning unit under `playback/` (`output/`, `audio/`, `player/`, `queue/`, `resolve/`, `recovery/`, `upgrade/`, `cache/`, `progress/`, `library/`, `session/`, `presence/`, `lyrics/`, `render/`) via constructor injection or narrow `Host` interfaces (`PlaybackService.kt <= 2,550` lines; see [PLAYBACK-ARCHITECTURE.md](PLAYBACK-ARCHITECTURE.md)).
- **Strict 3-Thread Audio Boundary:**
  - *Main:* ExoPlayers, `SessionQueue`, `OutputCoordinator`, session commands.
  - *Media3 loader:* `PlaybackStreamResolver` (blocking URL/cipher/add-on resolution allowed here, never on Main).
  - *Audio / native:* `BitPerfectRoutingSink`, `SessionDsp`, Oboe/libusb/FFmpeg/DSD callbacks — strictly lock-free, allocation-free, and non-blocking.
- **Deterministic Routing, Focus & Recovery:** Serialize all output changes through `OutputCoordinator` (bounded waits). Keep Direct Source Stream and Seamless Quality Upgrade distinct. Follow [BITPERFECT-ROUTING.md](BITPERFECT-ROUTING.md) for per-DAC `DacMemory` (40% start, 60% Android release cap), 500 ms external-focus release vs. 5 s user-pause hold, 1 s reclaim debounce, and `Shown Volume == Applied Volume`. Return `SettableFuture` resolved at commit for deferred `SimpleBasePlayer` commands. Output errors never skip tracks or spend retry budgets (`AudioErrorRecovery`); retire old players before rebuilding; give `CanvasArtworkPlayer` a lean `DefaultLoadControl`.
- **Multi-Source Queue, History & Add-ons:** Preserve queue, Play/Shuffle intent, manual order, paused state, and `LOCAL_ONLY` vs. `ONLINE_AND_LOCAL` isolation across Online, Downloaded, Local, SMB, WebDAV, and split `.cue` tracks. Keep YouTube watch-history intact across lossless upgrades while isolating Local files on-device; preserve `q`-only add-ons (ranking up to 15 candidates).

## 3. Android, Compose & Multi-Form-Factor (`:app`, `:sharedUi`, `:tv`, `:wearos`)

- **Lifecycle & Budgets:** Collect with `collectAsStateWithLifecycle()`, gate visual clocks on foreground visibility (`ProcessLifecycleOwner`), use WorkManager for sync (`PlaylistSync`), keep `ProfileInstaller` healthy, and trim caches in `BitChordApplication.trimUiCaches()`. Preserve `r8:8.13.23`, `MainActivity.BitChordApp` < 64 KB, `<= 240` DEX registers (`DexRegisterBudgetTest`), 16 KB ELF alignment, user data/signing keys, `prefs.all.isEmpty()` new-install defaults, and `BackupFile` v1 compatibility.
- **Compose Performance & Bitmaps:** Use `@Immutable`/`@Stable` params, lambda-deferred `offset`/`graphicsLayer`, `drawWithCache`, `Args`/`Prefs`/`Modals` holders on giant screens, stable `Lazy*` keys, and synchronous `requestScrollToItem`. Use `rememberCompactArtworkRequest(url, px)` in lists (never `Size.ORIGINAL`). Pre-bake vinyl textures on `Dispatchers.Default` into LRU `ImageBitmap` caches keyed by `videoId`; derive swipe/lift/tonearm Frame-1 state synchronously.
- **Visual System & Form Factors:** Follow ReChord's Apple Music-inspired monochrome + Liquid Glass (`Haze`) palette (no stock M3 purple) with full toggleable Settings parity (`reduceDynamicBlur`, `reduceAnimation`, Light/Dark/AMOLED). Support Portrait, Landscape (90°/270°), DAPs (`320–360dp` / `560–720×360dp`), Car (`640×360dp`–`1280×720dp`), Tablets, TV (`:tv` D-pad), and Wear OS (`:wearos` over `WearProtocol.kt`). Enforce `navigationBars ∪ displayCutout` horizontal insets at Activity root and inside every sheet/dialog/popup; keep landscape bars side-by-side (`<= 880dp`), `32.dp` A–Z gutter, and `Obsidian Vinyl R` icon parity.

## 4. Native C++17 / JNI, Data / Networking & Companion Targets

- **C++17 / JNI (`app/src/main/cpp/`, `native/`):** Validate all JNI pointers/lengths/bounds, check `ExceptionCheck()` after JVM calls, release local refs in loops, pair `NewGlobalRef`/`DeleteGlobalRef`, keep audio callbacks lock/alloc-free, and preserve `-fvisibility=hidden`, `exports.map`, 16 KB alignment, and IEEE vs. `-ffast-math` per target.
- **Data & Networking:** Use Ktor 3 + `kotlinx-serialization` + OkHttp + SMBJ/WebDAV with streaming I/O (`encodeToStream`/`decodeFromStream`/`useLines`), `EncryptedSharedPreferences` for secrets, capped singleton caches, closed SMB/WebDAV streams on every error path, split `.cue` container safety, and redacted opt-in **Settings → Diagnostics**.
- **Go (`backend/`) & Web/API (`web/`, `rechord-api/`):** Guard shared Go state with mutexes/channels (`go test -race ./...`), bound handler timeouts, preserve `ListenTogether` schemas. In `web/`, enforce strict TS, fine-grained Zustand selectors, TanStack Query/Virtual, and audio/WASM disposal on unmount; test `rechord-api/` via `node --test`.

## 5. Delivery, Verification & Release Notes Standard

- **Local Verification:** Inspect `git diff` for exact signatures, imports, and `BitChordApp` growth before Gradle. Run `:shared:jvmTest`, `:sharedUi:jvmTest`, `:sharedUi:compileDebugKotlinAndroid`, `:app:compileDevDebugKotlin`, `:tv:compileDevDebugKotlin` (when shared/`BuildConfig` affects TV), targeted tests, and `LocaleStringsTest` (all 20 `strings.xml` catalogs). Launch AVDs visibly (never `-no-window`).
- **APKs, Docs & Releases:** Push verified code to the active branch (`preview-apk.yml` uploads unzipped `.apk`, `archive: false`). Keep `README.md <= 125` lines (`<= 600` words), preserve GPL-3.0 + upstream credits (`BitChord`, `Mochy Music`, `Auris`) in `README.md`/`NOTICE`, use `[skip ci]` for docs-only commits. For authorized `main` releases: bump `build.gradle.kts`, write `docs/releases/v<version>.md`, merge `develop` → `main`, verify workflows/assets.
- **Release Notes Standard (`docs/releases/v<version>.md`):** Customer-first plain English (zero class/file names or dev jargon like `OkHttp`/`MediaStore`/`LRU`/`xHCI`/`Ktor`); include `*Where to find it:*` with exact on-screen menu labels for every new feature/toggle; include a `## Community Thanks` section thanking external PR contributors by GitHub handle (e.g., `@username`) whenever community contributions ship in that release; mobile/TV-safe Markdown (`# ReChord vX.Y.Z`, 1–2 sentence intro, `## What's New`, `## Improvements & Fixes`, optional `> **Tip:**`, no raw HTML/wide tables); omit GPL-3.0/credits footer (auto-appended by CI).
- **Release Social Media Post (Hard — Automatic on Every `main` Merge):** Immediately after merging into `main` for any release, automatically include a ready-to-paste short social-media announcement in chat using this exact structure:
  - Opening line: `ReChord <version> is out!`
  - Blank line followed by a short, scannable `- ` bullet list of the key user-facing changes in plain English (zero class/file names or dev jargon).
  - Closing line thanking external community PR contributors by `@handle` whenever community PRs shipped in that release.

> Part of the ReChord docs: see the [Documentation Map](../AGENTS.md#documentation-map).
