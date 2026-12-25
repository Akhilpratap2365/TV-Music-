---
trigger: glob
globs: "app/src/main/java/com/music/bitchord/data/**/*.kt, app/src/main/java/com/music/bitchord/auth/**/*.kt, app/src/main/java/com/music/bitchord/download/**/*.kt, shared/**/*.kt"
---
# Data, Storage & Networking Rules

- **Networking & Serialization:** Use shared Ktor 3 + `kotlinx-serialization-json`. Never hardcode private tokens, signing keys, or override user-configured server URLs. Keep `InnerTubeX` and stripped `NewPipeExtractor` dependencies aligned.
- **Local Storage & Continuity:** Use `EncryptedSharedPreferences` (`security-crypto`) for auth/session secrets and `SharedPreferences` for settings/capability caches (`rechord_dac_capabilities`). Preserve existing user data, indexes, playlists, and listening history across upgrades.
- **Single Write Owner, Schema & Request Coalescing:** Route every source, fallback reader, writer, and consumer through one canonical normalization contract and one write owner per store/cache. Coalesce concurrent identical network/disk fetches by key (singleflight) to prevent duplicate calls. Derive disk-cache schema versions from the owning parser/model, scope in-memory caches to snapshot identity, fail closed on malformed writes, and keep read/write fallback fields symmetric.
- **Resilience & Redacted Diagnostics:** Retain valid cached data across transient failures and isolate optional enrichments from primary playback/library flows. Keep **Settings → Diagnostics** opt-in with bounded, redacted logs (no credentials, signed URLs, or local paths).
- **Low-RAM / DAP Memory & Stream Hygiene:**
  - Cap all singleton `ConcurrentHashMap`/`MutableSet` caches and clear trimmable ones in `BitChordApplication.trimUiCaches()` (gate live visual/widget fallback clears to background/`onLowMemory`).
  - Never copy-on-write full snapshots (`toSet()`/`toMap()`) inside per-item loops; use `ConcurrentHashMap`/`newKeySet()`.
  - Never fan out unbounded `list.map { async { ... } }` over large libraries (use fixed N-worker pools) or `O(n²)` `list.find`/`any` scans (index by `videoId`).
  - Stream large disk caches (`encodeToStream`/`decodeFromStream`/`bufferedReader().useLines`/`bufferedWriter()`)—never whole-file `readText()`/`encodeToString()`/`joinToString("\n")` or uncapped `readBytes()` on media files. Close WebDAV `InputStream`s and SMB handles on every skip/error path.
- **Split `.cue` & Cross-Fork Backups:** Clipped `.cue` tracks (`clipStartMs != null`) share one physical `localUri`: key hides/tag overrides by `videoId`, block deleting/rewriting the shared file from a split track, and match `.m3u`/`.cue` imports against raw unsplit songs. Keep `BackupFile` compatible with BitChord/forks (`SCHEMA_VERSION = 1`, defaulted fields, `"app"` key validation, `DEVICE_LOCAL` exclusion, type-mismatch isolation in `AppSettings.importPrefs()`).

> Part of the ReChord docs: see the [Documentation Map](../../AGENTS.md#documentation-map).
