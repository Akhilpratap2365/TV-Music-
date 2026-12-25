---
trigger: glob
globs: "app/src/main/java/com/music/bitchord/playback/**/*.kt, app/src/main/cpp/bitperfect/**"
---
# Audio Playback, DSP & USB DAC Rules

- **Thread-Safety & ANR Guard:** Use `anr-audit-and-fix` when triaging main-thread or service stalls. Guard shared transport/volume/sink state with explicit synchronization or single-threaded executors. Prevent EOS ring-buffer priming deadlocks, stale hardware read-backs overwriting optimistic volume steps, and crossfade spare players overwriting audible `AudioOutputStatus`.
- **USB & DAP Bit-Perfect Routing:**
  - Keep **Android 14+ USB** (`USB_ANDROID`) default on API 34+ without silently hijacking into exclusive `USB_DIRECT`.
  - Distinguish physical USB unplugs from kernel driver handoffs (no 3 s detach stall) and remember canceled USB permission prompts per attachment.
  - Keep `DirectAudioTrackTransport` pinned-device-free on DAP HALs rejecting post-build `setPreferredDevice`; preserve monotonic `playedFrames()` across EOS/rate-switch drains.
- **Volume Ownership (`DacMemory` / `VolumeKind`):**
  - ReChord volume controls Direct USB and the Android bit-perfect mixer (saved per-DAC level, else **40%**; save only listener-set levels, one per `VolumeKind`; software fallback still reports **100 / 100 · Bit-Perfect**).
  - Other Android outputs follow Android media volume (scaled only by `MediaVolumeGuard` while Android shows > 60% and refuses). On Direct USB close, open DAC fully (**60%** if Android last refused that DAC's media volume), then best-effort set USB Android media volume to the saved level, else 60% (never pausing/delaying/failing playback).
  - **Shown Volume == Applied Volume:** Now Playing and Settings sliders must show the active DAC/mixer/media/guarded level, re-read on output change, Android volume change, and post-drag—never a stale prior output level.
- **Output Coordinator & Player Rebuild Ordering:** Funnel every output trigger through `OutputCoordinator` (serialized, uncancelled, bounded waits). Playback continues on the next output honoring play/pause (only Bluetooth loss pauses). Output errors never skip tracks or burn retry budgets (`AudioErrorRecovery`); readiness polls stay side-effect-free. Switching away from `USB_DIRECT`: release old players and await `BitPerfectOutput.normalOutputPending()` *before* probing `shouldEnableFloatOutput()` and rebuilding.
- **Focus Handoff & Lead-In Silence:** External audio focus loss releases Direct USB / Android 14+ bit-perfect / AAudio exclusive after **500 ms** (user pause holds **5 s**; ducking does not release). Reclaim waits **1 s** after focus returns unless user presses Play. Play per-DAC lead-in silence (default 0.5 s) *only* on USB outputs when DAC, driver, rate, or wire depth changes—never on wired/normal outputs, same-format track changes, or same-format seeks.
- **Media3 Commands, Autoplay/Repeat & Local Quality Path:** Return `SettableFuture` resolved at commit for deferred `SimpleBasePlayer` commands (`handleSeek`, `handleSetPlayWhenReady`)—never `immediateVoidFuture()`. Pair `PlayerRebuilder` retirements with `rebuildHost.releaseOld()` in `PlaybackService.onDestroy()`. Give `CanvasArtworkPlayer` a lean `DefaultLoadControl`. Never raise `SERVICE_LINE_BUDGET` (`<= 2,550` lines); extract helpers under `playback/` and always run `PlaybackArchitectureTest` before committing/pushing. Keep Repeat (`Off` / `All` / `One`) independent from Autoplay (never hide, stash, or block Autoplay on `REPEAT_MODE_ALL`; only the Autoplay toggle controls Autoplay, and when Autoplay is ON + Repeat All is ON, Autoplay stays visible and plays next after the current queue). Keep direct local file playback isolated from online quality-upgrade races and never flash online `"High quality"` badges (`NerdStats` publishes only once `player.audioFormat` is confirmed for the active `mediaId` with non-blank `mimeType`).

> Part of the ReChord docs: see the [Documentation Map](../../AGENTS.md#documentation-map).
