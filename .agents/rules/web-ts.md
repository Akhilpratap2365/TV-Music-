---
trigger: glob
globs: "web/**/*.ts, web/**/*.tsx, rechord-api/**/*.js"
---
# Web (TypeScript / React) & API Rules

- **Strict TypeScript & Shared Contracts:** Keep strict typing with zero untyped `any` leaks; place shared domain types/parsers in `web/shared/` (`@bitchord/shared`) rather than duplicating across `web/app/` and `web/extension/`.
- **React 19 & State Hygiene:** Use fine-grained Zustand selectors (`useStore(s => s.field)`) to avoid store-wide re-renders. Keep components thin and push data transforms/audio orchestration into dedicated hooks or modules.
- **Data Fetching & Virtualized Lists:** Use consistent TanStack Query cache keys and targeted invalidation (avoid duplicate fetches). Render large track/library lists with `@tanstack/react-virtual` and stable keys.
- **Media, WASM & Worker Cleanup:** Always dispose `hls.js`, `shaka-player`, `AudioContext`, `onnxruntime-web` sessions, `signalsmith-stretch` nodes, and Web Workers on unmount or track/source switch to prevent memory and audio leaks.
- **Verification (`web/` & `rechord-api/`):** Run `npm run typecheck` and `npm test` (`vitest` in `web/app/`, `node --test` in `rechord-api/`) before committing. Never hardcode private tokens or deployment secrets.

> Part of the ReChord docs: see the [Documentation Map](../../AGENTS.md#documentation-map).
