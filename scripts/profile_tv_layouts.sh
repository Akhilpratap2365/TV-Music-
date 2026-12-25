#!/usr/bin/env bash
# Profile all 5 TV Music+ player layouts independently on Android TV (e.g. Croma Pro QLED 4K, 2 GB RAM).
# Separately measures:
#   - Frame rendering times (p50/p90/p95/p99, janky/dropped frames) via `dumpsys gfxinfo framestats`
#   - Render-thread-to-GPU comparative stage durations (NOT pure GPU time; includes queueing/scheduling)
#   - For exact hardware GPU attribution on Android 14, capture a Perfetto FrameTimeline trace:
#       adb shell perfetto -o /data/misc/perfetto-traces/tv_music.pftrace -t 15s sched gfx view
#   - Graphics & heap memory (`TOTAL PSS`, `Native Heap`, `Graphics`, `EGL/GL mtrack`) via `dumpsys meminfo`
#   - CPU usage via `dumpsys cpuinfo`
#
# Usage:
#   adb connect <TV_IP>:5555
#   bash scripts/profile_tv_layouts.sh [package_name] [duration_seconds]
#   bash scripts/profile_tv_layouts.sh --soak [minutes] [package_name]
#
# Defaults:
#   package_name     = com.music.rechord.tv
#   duration_seconds = 20

set -euo pipefail

if ! command -v adb >/dev/null 2>&1; then
  echo "Error: adb not found in PATH. Install Android Platform-Tools first."
  exit 1
fi

if ! command -v python3 >/dev/null 2>&1; then
  echo "Error: python3 not found in PATH (required to parse gfxinfo PROFILEDATA)."
  exit 1
fi

parse_gpu_framestats() {
  local gfx_file="$1"
  python3 - "$gfx_file" << 'PY'
import sys

path = sys.argv[1]
lines = open(path, encoding="utf-8", errors="ignore").read().splitlines()
in_data = False
header = []
gpu_ms = []
cpu_draw_ms = []
for ln in lines:
    if ln.startswith("---PROFILEDATA---"):
        in_data = not in_data
        continue
    if not in_data:
        continue
    if ln.startswith("Flags,"):
        header = [h.strip() for h in ln.split(",")]
        continue
    if not header or not ln.strip():
        continue
    parts = ln.split(",")
    if len(parts) < len(header):
        continue
    idx = {name: i for i, name in enumerate(header)}
    try:
        # CPU render thread time: IssueDrawCommandsStart -> FrameCompleted (or SwapBuffersCompleted)
        issue = int(parts[idx["IssueDrawCommandsStart"]]) if "IssueDrawCommandsStart" in idx else 0
        frame_done = int(parts[idx["FrameCompleted"]]) if "FrameCompleted" in idx else 0
        gpu_done = int(parts[idx["GpuCompleted"]]) if "GpuCompleted" in idx else 0
        intended = int(parts[idx["IntendedVsync"]]) if "IntendedVsync" in idx else 0
        if issue > 0 and intended > 0 and issue >= intended:
            cpu_draw_ms.append((issue - intended) / 1e6)
        if gpu_done > 0 and issue > 0 and gpu_done >= issue:
            gpu_ms.append((gpu_done - issue) / 1e6)
        elif frame_done > 0 and issue > 0 and frame_done >= issue:
            gpu_ms.append((frame_done - issue) / 1e6)
    except Exception:
        continue

def pct(vals, p):
    if not vals:
        return "n/a"
    s = sorted(vals)
    k = min(len(s) - 1, max(0, int(round((p / 100.0) * (len(s) - 1)))))
    return f"{s[k]:.2f}ms"

print(f"{pct(cpu_draw_ms, 95)},{pct(gpu_ms, 50)},{pct(gpu_ms, 95)}")
PY
}

# Optional 30-60 min soak mode for long-running playback leak checks
if [[ "${1:-}" == "--soak" ]]; then
  SOAK_MINS="${2:-30}"
  PKG="${3:-com.music.rechord.tv}"
  OUT_DIR="tv_soak_report_$(date +%Y%m%d_%H%M%S)"
  mkdir -p "$OUT_DIR"
  CSV="$OUT_DIR/soak.csv"
  echo "minute,total_pss_kb,native_heap_kb,graphics_kb,egl_mtrack_kb,jank_pct,cpu_line" > "$CSV"
  echo "=== TV Music+ Soak Test (${SOAK_MINS} min) on $PKG ==="
  for ((m=1; m<=SOAK_MINS; m++)); do
    adb shell dumpsys gfxinfo "$PKG" reset >/dev/null
    sleep 60
    GFX="$OUT_DIR/min_${m}_gfx.txt"
    MEM="$OUT_DIR/min_${m}_mem.txt"
    CPU="$OUT_DIR/min_${m}_cpu.txt"
    adb shell dumpsys gfxinfo "$PKG" framestats > "$GFX"
    adb shell dumpsys meminfo "$PKG" > "$MEM"
    adb shell dumpsys cpuinfo | grep -i "$PKG" > "$CPU" || true
    jank_pct=$(grep -m1 "Janky frames:" "$GFX" | sed -n 's/.*(\([0-9.]*%\)).*/\1/p' || echo "0%")
    total_pss=$(grep -m1 "TOTAL PSS:" "$MEM" | awk '{print $3}' || echo "0")
    native_kb=$(grep -m1 "Native Heap" "$MEM" | awk '{print $3}' || echo "0")
    graphics_kb=$(grep -m1 "Graphics:" "$MEM" | awk '{print $2}' || echo "0")
    egl_kb=$(grep -m1 "EGL mtrack" "$MEM" | awk '{print $3}' || echo "0")
    cpu_line=$(head -n 1 "$CPU" | tr ',' ';' | xargs || echo "n/a")
    echo "$m,$total_pss,$native_kb,$graphics_kb,$egl_kb,$jank_pct,\"$cpu_line\"" >> "$CSV"
    echo "[min $m/$SOAK_MINS] PSS=${total_pss}KB Native=${native_kb}KB Graphics=${graphics_kb}KB EGL=${egl_kb}KB Jank=$jank_pct"
  done
  echo "Soak report written to $CSV"
  exit 0
fi

PKG="${1:-com.music.rechord.tv}"
DURATION="${2:-20}"
OUT_DIR="tv_profile_report_$(date +%Y%m%d_%H%M%S)"
LAYOUTS=("Default" "Vinyl" "Poster" "TapeDeck" "Speaker")

mkdir -p "$OUT_DIR"
SUMMARY_CSV="$OUT_DIR/summary.csv"
echo "layout,total_frames,janky_frames,jank_pct,frame_p50,frame_p90,frame_p95,frame_p99,ui_issue_p95,render_to_gpu_diag_p50,render_to_gpu_diag_p95,total_pss_kb,native_heap_kb,graphics_mem_kb,egl_mtrack_kb,cpu_line" > "$SUMMARY_CSV"

echo "=== TV Music+ 5-Layout Profiler ==="
echo "Package : $PKG"
echo "Window  : ${DURATION}s per layout"
echo "Output  : $OUT_DIR/"
echo ""

for layout in "${LAYOUTS[@]}"; do
  echo "-------------------------------------------------------------------"
  read -r -p "Switch TV Music+ Now Playing to [$layout] layout (playing a song with lyrics), then press ENTER..."
  echo "Resetting gfxinfo counters for $layout..."
  adb shell dumpsys gfxinfo "$PKG" reset >/dev/null
  echo "Sampling [$layout] for ${DURATION}s..."
  sleep "$DURATION"

  GFX_FILE="$OUT_DIR/${layout}_gfxinfo.txt"
  MEM_FILE="$OUT_DIR/${layout}_meminfo.txt"
  CPU_FILE="$OUT_DIR/${layout}_cpuinfo.txt"

  adb shell dumpsys gfxinfo "$PKG" framestats > "$GFX_FILE"
  adb shell dumpsys meminfo "$PKG" > "$MEM_FILE"
  adb shell dumpsys cpuinfo | grep -i "$PKG" > "$CPU_FILE" || true

  total_frames=$(grep -m1 "Total frames rendered:" "$GFX_FILE" | awk '{print $4}' || echo "0")
  janky_frames=$(grep -m1 "Janky frames:" "$GFX_FILE" | awk '{print $3}' || echo "0")
  jank_pct=$(grep -m1 "Janky frames:" "$GFX_FILE" | sed -n 's/.*(\([0-9.]*%\)).*/\1/p' || echo "0%")
  p50=$(grep -m1 "50th percentile:" "$GFX_FILE" | awk '{print $3}' || echo "0ms")
  p90=$(grep -m1 "90th percentile:" "$GFX_FILE" | awk '{print $3}' || echo "0ms")
  p95=$(grep -m1 "95th percentile:" "$GFX_FILE" | awk '{print $3}' || echo "0ms")
  p99=$(grep -m1 "99th percentile:" "$GFX_FILE" | awk '{print $3}' || echo "0ms")

  gpu_stats=$(parse_gpu_framestats "$GFX_FILE")
  ui_issue_p95=$(echo "$gpu_stats" | cut -d',' -f1)
  gpu_p50=$(echo "$gpu_stats" | cut -d',' -f2)
  gpu_p95=$(echo "$gpu_stats" | cut -d',' -f3)

  total_pss=$(grep -m1 "TOTAL PSS:" "$MEM_FILE" | awk '{print $3}' || echo "0")
  native_kb=$(grep -m1 "Native Heap" "$MEM_FILE" | awk '{print $3}' || echo "0")
  graphics_kb=$(grep -m1 "Graphics:" "$MEM_FILE" | awk '{print $2}' || echo "0")
  egl_kb=$(grep -m1 "EGL mtrack" "$MEM_FILE" | awk '{print $3}' || echo "0")
  cpu_line=$(head -n 1 "$CPU_FILE" | tr ',' ';' | xargs || echo "n/a")

  echo "$layout,$total_frames,$janky_frames,$jank_pct,$p50,$p90,$p95,$p99,$ui_issue_p95,$gpu_p50,$gpu_p95,$total_pss,$native_kb,$graphics_kb,$egl_kb,\"$cpu_line\"" >> "$SUMMARY_CSV"
  echo "Captured $layout -> frames=$total_frames jank=$janky_frames ($jank_pct) frame_p95=$p95 render_to_gpu_diag_p95=$gpu_p95 PSS=${total_pss}KB GraphicsMem=${graphics_kb}KB EGL=${egl_kb}KB"
done

echo ""
echo "=== Profiling Complete ==="
cat "$SUMMARY_CSV"
