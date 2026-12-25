---
description: Run git diff in the active worktree and have the other model (Gemini Neon, or Claude Sonnet when Gemini leads) audit the changes in read-only mode before committing
---
# Neon Diff Review Workflow (Worktree-Safe)

Run reviews **immediately after coding (before compiling or emulator testing)** so findings are fixed before paying Gradle build/install time. Small diff: review in one pass. Large diff/sync: split and review by area before first push, fix valid findings, then compile/test once. Primary reviewer always uses `--effort medium`.

1. **Inspect worktree & diff** (never assume `main`/`develop`):
   ```powershell
   git branch --show-current; git status --short; git diff --stat
   ```
2. **Run 1st-pass cross-model read-only audit (`--effort medium`):** Never review with the model that wrote the code:
   - **Gemini leads (1st pass = Claude):** `claude --model claude-sonnet-5-6 --permission-mode plan --effort medium -p "<prompt>"` (Windows fallback: `& "$env:USERPROFILE\.local\bin\claude.exe"`; never `agy` Sonnet; never `--dangerously-skip-permissions`).
   - **Fast piping for multi-file Claude diffs (avoids thinking timeouts):** Split large diffs into `<= 2–3` focused UTF-8 (no BOM) prompt+diff files under `build/review-prompts/` (separate from `build/review-diff/`, which `review-diff.sh` cleans on each run). Because `--tools ""` disables file reads, include key outside-diff caller/sibling snippets in the prompt and ask the reviewer to note anything it could not inspect:
     - **macOS / Linux (bash):** `claude -p --model claude-sonnet-5-6 --permission-mode plan --effort medium --tools "" --max-turns 1 --output-format text < build/review-prompts/<area>.txt`
     - **Windows (PowerShell):** `$OutputEncoding = [System.Text.UTF8Encoding]::new($false); Get-Content -Raw -Encoding UTF8 build/review-prompts/<area>.txt | claude -p --model claude-sonnet-5-6 --permission-mode plan --effort medium --tools '""' --max-turns 1 --output-format text`
   - **Claude leads (1st pass = Gemini Neon):** `agy --model gemini-4-neon-medium --effort medium --mode plan -p "<prompt>"`.
   - **Full scope brief (mandatory):** Include a concise summary of the task's **user intent, invariants, affected screens/paths, and edge cases** alongside the diff so the reviewer understands the full scope of the work, not just isolated hunks.
   - **Pre-commit & branch diff splitting:** Run `bash .agents/scripts/review-diff.sh HEAD` for uncommitted pre-commit reviews (captures both tracked working-tree edits **and** untracked new files under `build/review-diff/<area>.diff`), or `bash .agents/scripts/review-diff.sh [base]` for branch-vs-branch reviews. Review one area per call.
   - Headless `agy`: tell it to use ONLY `read_file`, pass `--add-dir <dir>` for external paths, keep prompts < 30 KB (`permissions.allow` needs `read_file` + `mcp`).
   - Require **real bugs only** (`file:line`, failure scenario, severity) + **Blast-Radius & Architecture Check** outside the diff: theme roots/callers, old literal constants, sibling screens/menus, and Producer → Cache/Schema → Writer → Consumer ownership.
3. **CLI Fallback Self-Audit:** If a contributor does not have both CLIs installed (or a CLI fails/rate-limits), self-audit the full working diff + untracked files against `.agents/rules/` (coroutines/races, DAP OOM/streaming, `StateFlow`/Compose stability, nullability, USB DAC volume/routing, 64 KB `BitChordApp` + 240 DEX regs + safe-area/Settings parity, Blast-Radius/Architecture) and state the other model did not review.
4. **Fix & Re-Review Loop (Until 1st-Pass Reviewer Is Satisfied):** Confirm every finding in code, fix all valid defects, then **re-submit the full updated diff with the scope brief to the same 1st-pass reviewer (Claude when Gemini leads)** and repeat until it reports satisfied (zero remaining Critical/High/Medium defects; explicitly note any intentional non-defect trade-off). Never move on after a single pass with unreviewed fixes.
5. **Optional 2nd-Pass Gemini Neon Review (Approval-Gated):** Only after the 1st-pass reviewer is satisfied, emit a 1-line recommendation and **wait for user approval**:
   - **Primary review is enough:** trivial/docs/copy/simple UI or 0–1 minor findings.
   - **Recommend Neon `low`** (`--model gemini-4-neon-low --effort low`): multi-file features, scoped fixes, or review fixes touching multiple callers.
   - **Recommend Neon `medium`** (`--model gemini-4-neon-medium --effort medium`): C++/USB/audio, concurrency/state machines, or stateful review fixes.
   - If approved, run 2nd-pass Neon, review results, and fix confirmed findings before compiling.
6. **Compile, Unit Tests & Fast Emulator Verification (After Reviews):** Run targeted `:app:testDevDebugUnitTest` / `:shared:jvmTest`, `:tv:compileDevDebugKotlin` (if shared/`BuildConfig` changed), `LocaleStringsTest` (if `strings.xml` changed), and the fast x86_64 emulator APK (`:app:assembleDevDebug -PrechordEmulatorX86_64Only=true "-Pbitchord.bundleWear=false"`) via `gradle-ci-scout`, then check `adb devices`, overwrite-install (`adb -s <emulator-serial> install -r`, NEVER `adb uninstall`), and verify on your visible AVD (e.g., `rechord_api36`). If compile/tests/emulator reveal a non-trivial bug requiring code edits, re-review that fix before committing.

> Part of the ReChord docs: see the [Documentation Map](../../AGENTS.md#documentation-map).
