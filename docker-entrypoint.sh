#!/usr/bin/env bash
set -euo pipefail

PORT="${PORT:-3456}"
NODE_HEAP_MB="${NODE_MAX_OLD_SPACE_MB:-96}"
if [ -z "${BUILD_TIME:-}" ] && [ -f /app/.build-time ]; then
  BUILD_TIME="$(tr -d '\r\n' < /app/.build-time)"
  export BUILD_TIME
fi
SERVER_PID=""
PUB_PID=""

cleanup() {
  local sig="${1:-TERM}"
  if [ -n "$PUB_PID" ] && kill -0 "$PUB_PID" 2>/dev/null; then
    kill "-${sig}" "$PUB_PID" 2>/dev/null || true
  fi
  if [ -n "$SERVER_PID" ] && kill -0 "$SERVER_PID" 2>/dev/null; then
    kill "-${sig}" "$SERVER_PID" 2>/dev/null || true
  fi
  wait 2>/dev/null || true
}

trap 'cleanup TERM; exit 0' TERM
trap 'cleanup INT; exit 0' INT

node "--max-old-space-size=${NODE_HEAP_MB}" server.mjs &
SERVER_PID=$!

# Wait for server.mjs to listen before launching the HLS publisher
ready=0
for _ in $(seq 1 30); do
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then
    echo "[entrypoint] server.mjs exited before becoming healthy." >&2
    exit 1
  fi
  if node -e "fetch('http://127.0.0.1:${PORT}/healthz').then(r => process.exit(r.ok ? 0 : 1)).catch(() => process.exit(1))" 2>/dev/null; then
    ready=1
    break
  fi
  sleep 0.5
done

if [ "$ready" -ne 1 ]; then
  echo "[entrypoint] Timed out waiting for server.mjs /healthz on port ${PORT}." >&2
  cleanup TERM
  exit 1
fi

node "--max-old-space-size=${NODE_HEAP_MB}" publisher/hls-publisher.mjs &
PUB_PID=$!

# Exit if either process dies so Fly.io restarts the machine cleanly
set +e
wait -n "$SERVER_PID" "$PUB_PID"
exit_code=$?
set -e

echo "[entrypoint] Child process exited (code=${exit_code}); stopping remaining process..." >&2
cleanup TERM
exit "${exit_code:-1}"
