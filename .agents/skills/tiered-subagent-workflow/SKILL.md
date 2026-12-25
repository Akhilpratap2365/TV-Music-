---
name: tiered-subagent-workflow
description: MANDATORY for every /plan, feature, bug fix, codebase exploration, UI layout review, and build/CI verification across all projects. Automatically applies the user's pre-authorized 3-tier subagent routing (flash_lite runner/watcher, flash code/line-range scout, pro UI layout reviewer, pro/inherit planner & coder) without manual prompting.
---
# Tiered Subagent Workflow (Auto-Applied)

Pre-authorized 3-tier routing—apply automatically without asking the user to confirm tiers.

## Core Gates (Mandatory)
1. **Evidence First & Graphify Sync:** Check `graphify-local` `graph_stats` (`Built at commit` vs `HEAD`) and run `graphify update .` whenever stale (or after commits/pulls/merges). Use `graphify-local` (`affected`, `import_cycles`, `query_graph`) plus exact `file:///...#Lstart-Lend` reads before planning; never guess root causes or callers, and never stage `graphify-out/`.
2. **No Code Before Approval:** Stay read-only (no edits, branch switches, or modifying commands) until explicit `/plan` approval.
3. **Plain-English Chat:** Keep `implementation_plan.md` technical; write chat summaries in plain English (no Kotlin/Compose jargon).
4. **Pre-Presentation Gap Audit (5/5):** Before every `/plan`, silently audit and close gaps across:
   - (1) **Full-Pipeline Callers & Sibling Parity:** Producer → Cache/Schema → Writer → Consumer + **every sibling provider, endpoint, ranking/sorting tiebreaker**, card, dialog, badge, search, CI, `:shared`/`:tv`/`web/`.
   - (2) **Track, Mode, Runtime-State & International Edges:** Online, Downloaded (`file://`), Local, SMB, WebDAV, split `.cue`, `LOCAL_ONLY` vs. `ONLINE_AND_LOCAL`, **unset/late runtime fields (`duration = 0`, loading states), legacy/user-edited data, and cross-script/international inputs**.
   - (3) **Offline & Cache Hygiene:** Never cache offline/timeout errors; wire `trimMemory()` into `trimUiCaches()`; verify reconnect.
   - (4) **Persistence & Locales:** `AppSettings.exportPrefs()`, all 20 `strings.xml` catalogs (`LocaleStringsTest`), schema versions.
   - (5) **Safety & Budgets:** Escaping, `PlaybackService <= 2,550` lines, `<= 240` DEX registers.
   Include `Gap Audit: passed (5/5 checks)` in every `/plan`.
5. **Effort & Badge:** Flag upfront if planning needs `High`; add a 1-line coding model + effort recommendation (`Low`/`Medium`/`High`) at every `/plan` gate, plus `Workflow: tiered-subagent-workflow [...]`.

## Tier Roles

| Tier | Role | Responsibilities | Guardrails |
| :--- | :--- | :--- | :--- |
| **`flash_lite`** | `gradle-ci-scout` / runner | Runs `./gradlew`, CI (`gh run watch`), retries/fallbacks (`--offline`/mirror), `git status`, clean merges (`< 200` tok). | Never fix compile errors/conflicts. Never poll `manage_task`; set `NotificationTimeoutSeconds` (`300`). Confirm rebuilt APK `LastWriteTime` after builds, match the exact pushed commit SHA in `gh run watch`, and never report CI early while `queued`/`in_progress`. Use `curl.exe -sSL -H "Authorization: Bearer $token"` for `archive: false` APKs; set `JAVA_HOME` before `apksigner.bat`. |
| **`flash`** | `search-scout` | Traces callers/state owners; returns exact `file:line` evidence (`< 250` tok). | Read-only; no raw file dumps. |
| **`pro`** | `ui-layout-reviewer` | Audits UI across Portrait, Landscape (90°/270°), DAP (`560–720×360dp`), Car (`640×360dp`–`1280×720dp`), Tablet, insets, Settings parity (`< 250` tok). | UI/layout tasks only; read-only. |
| **`pro`/`inherit`** | Lead Agent | Plans via `flash` + `agy-fast`, codes surgical edits, runs `android preview render`, diagnoses failures. | Never read giant files in full; no code before approval. |
| **`neon-review`** | 1st pass: other model (`--effort medium`, Claude when Gemini leads); 2nd pass: Neon (approval-gated) | Scope-aware pre-commit read-only `git diff` audit (`/neon-review`), looped until 1st-pass reviewer is satisfied. | Plan mode only; no `--dangerously-skip-permissions`; brief full task scope; verify findings in code and re-review full updated diff until clean. |

## Execution Flow & Fallbacks
1. **Investigate (`graphify-local` + `flash` + `agy-fast`):** Ensure `graphify-out/` matches `HEAD` (`graphify update .` if stale), trace reverse callers via `affected`/`import_cycles`, and gather `file:line` evidence/outlines (fallback: batched `rg` + ranged reads).
2. **Plan (`pro`/`inherit`):** Run 5/5 Gap Audit, write `implementation_plan.md`, run `pro` UI reviewer on UI tasks, present plain-English summary + effort recommendation.
3. **Implement (Contract-First Multi-File Order):** Read the top imports block (`L1–L50`) of every target file in parallel before adding symbols/helpers, verify every import and call signature, and batch edits in dependency order: **(1)** `:shared` models/settings + `:sharedUi` contracts (`PlayerHost`, `PlayerState`), **(2)** `:app`/`:tv` wiring + callers found via `affected`/search, **(3)** all 20 `strings.xml` catalogs (one portable script) + unit tests. Do NOT run slow full Gradle builds or emulator installs before code reviews finish.
4. **Cross-Model Reviews (`/neon-review`) First:**
   - **1st pass:** Generate pre-commit area diffs with `bash .agents/scripts/review-diff.sh HEAD` (includes tracked edits + untracked new files), brief the other model (`claude --model claude-sonnet-5-6 --permission-mode plan --effort medium` when Gemini leads, using `--tools "" --max-turns 1` piping from `build/review-prompts/` on large diffs; self-audit if CLI unavailable) with full scope + diff, review results, fix confirmed bugs, and **re-run full-diff review on that same 1st-pass reviewer until satisfied**.
   - **2nd pass (approval-gated):** Emit the 2nd-pass Gemini Neon recommendation; if approved, run Neon, review results, and fix confirmed findings before compiling.
5. **Compile & Unit Tests (Once, After Reviews):** Run targeted unit tests, `:tv:compileDevDebugKotlin` (when shared/`BuildConfig` changed), and the fast x86_64 emulator APK (`:app:assembleDevDebug -PrechordEmulatorX86_64Only=true "-Pbitchord.bundleWear=false"`) via `flash_lite` (`--console=plain --quiet`). For UI edits, run `android preview render` when useful.
6. **Visible Emulator 3-Way Verification:** Check `adb devices` and pass `-s <emulator-serial>` to every `adb` command (so attached physical devices are never touched). Confirm fresh `app-dev-x86_64-debug.apk` `LastWriteTime`, overwrite-install via `adb -s <emulator-serial> install -r` (**NEVER `adb uninstall`**), verify ART (`adb -s <emulator-serial> shell cmd package compile -m verify -f com.rechord.preview`), capture settled PNGs + `pro` UI Layout Reviewer, and check `adb -s <emulator-serial> logcat` (`0` crashes / `0` verification errors).

> Part of the ReChord docs: see the [Documentation Map](../../../AGENTS.md#documentation-map).
