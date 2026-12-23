#!/usr/bin/env bash
set -euo pipefail

# Fly.io mounts persistent volumes (/data) as root:root 0755 at VM boot.
# Fix ownership once at boot and immediately drop privileges to the non-root `node` user.
if [ "$(id -u)" -eq 0 ]; then
  mkdir -p /data /app/public/data
  chown -R node:node /data /app/public/data
  NODE_UID="$(id -u node)"
  NODE_GID="$(id -g node)"
  exec setpriv --reuid="$NODE_UID" --regid="$NODE_GID" --clear-groups "$0" "$@"
fi

PORT="${PORT:-3456}"
export PORT
NODE_HEAP_MB="${NODE_MAX_OLD_SPACE_MB:-96}"
if [ -z "${BUILD_TIME:-}" ] && [ -f /app/.build-time ]; then
  BUILD_TIME="$(tr -d '\r\n' < /app/.build-time)"
  export BUILD_TIME
fi

# Per-boot internal token so the co-located HLS publisher can call loopback-only endpoints
# (such as server-side pre-roll ad caching) without exposing them to external clients.
if [ -z "${INTERNAL_PUBLISHER_TOKEN:-}" ]; then
  INTERNAL_PUBLISHER_TOKEN="$(node -e "console.log(require('node:crypto').randomBytes(24).toString('hex'))")"
  export INTERNAL_PUBLISHER_TOKEN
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
for ((i = 0; i < 30; i++)); do
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then
    echo "[entrypoint] server.mjs exited before becoming healthy." >&2
    exit 1
  fi
  if node -e "fetch('http://127.0.0.1:' + (process.env.PORT || 3456) + '/healthz').then(r => process.exit(r.ok ? 0 : 1)).catch(() => process.exit(1))" 2>/dev/null; then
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

# Exit non-zero if either process dies unexpectedly so Fly.io restarts the machine cleanly
set +e
wait -n "$SERVER_PID" "$PUB_PID"
exit_code=$?
set -e

echo "[entrypoint] Child process exited (code=${exit_code}); stopping remaining process..." >&2
cleanup TERM
if [ "${exit_code}" -eq 0 ]; then
  exit 1
fi
exit "${exit_code}"
