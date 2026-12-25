---
trigger: glob
globs: "backend/**/*.go"
---
# Go Backend Rules (`backend/`)

- **Concurrency & State:** Guard shared hub, party, presence maps, and clocks with explicit mutexes or channel ownership; verify race-freedom with `go test -race ./...`.
- **Bounded & Clean Handlers:** Apply explicit context/read/write timeouts to HTTP and WebSocket handlers, handle context cancellation and graceful shutdown cleanly, validate inputs early, return consistent JSON errors, and never log secrets or PII.
- **Protocol Compatibility:** Preserve `protocol` message schemas expected by ReChord's Ktor WebSocket client (`ListenTogether`).

> Part of the ReChord docs: see the [Documentation Map](../../AGENTS.md#documentation-map).
