FROM rust:1-bookworm AS aac-builder

WORKDIR /build
COPY publisher/yamnet/aac-dec/Cargo.toml publisher/yamnet/aac-dec/Cargo.lock ./
COPY publisher/yamnet/aac-dec/src ./src
RUN cargo build --release --locked \
    && /build/target/release/clois-aac-dec --version

FROM node:22-bookworm-slim

# Install CA certificates for outbound HTTPS (RTÉ, ABAIR, Gemini, optional R2)
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates \
    && rm -rf /var/lib/apt/lists/*

COPY --from=aac-builder /build/target/release/clois-aac-dec /usr/local/bin/clois-aac-dec

WORKDIR /app

ARG BUILD_SHA=""
ARG BUILD_TIME=""
ENV BUILD_SHA=${BUILD_SHA} \
    BUILD_TIME=${BUILD_TIME} \
    NODE_ENV=production \
    HOST=0.0.0.0 \
    PORT=3456 \
    TRUST_PROXY=true \
    ENABLE_LIVE_DVR=false \
    ALLOW_PUBLIC_TRANSCRIBE=false \
    NODE_MAX_OLD_SPACE_MB=96

# Install MIT onnxruntime-node, prune non-matching OS/arch binaries, and fetch SHA-256 verified Apache-2.0 YAMNet
COPY publisher/yamnet/package.json publisher/yamnet/package-lock.json ./publisher/yamnet/
COPY publisher/yamnet/download-model.mjs ./publisher/yamnet/download-model.mjs
RUN npm ci --prefix /app/publisher/yamnet --omit=dev --ignore-scripts --no-audit --no-fund \
    && rm -rf \
        /app/publisher/yamnet/node_modules/onnxruntime-node/bin/napi-v6/darwin \
        /app/publisher/yamnet/node_modules/onnxruntime-node/bin/napi-v6/win32 \
    && ARCH="$(uname -m)" \
    && if [ "${ARCH}" = "aarch64" ] || [ "${ARCH}" = "arm64" ]; then \
        rm -rf /app/publisher/yamnet/node_modules/onnxruntime-node/bin/napi-v6/linux/x64; \
       else \
        rm -rf /app/publisher/yamnet/node_modules/onnxruntime-node/bin/napi-v6/linux/arm64; \
       fi \
    && node /app/publisher/yamnet/download-model.mjs

COPY LICENSE NOTICE ./
COPY LICENSES ./LICENSES/
COPY lib ./lib/
COPY server.mjs ad-cache.mjs ./
COPY publisher/hls-publisher.mjs publisher/word-align.mjs ./publisher/
COPY publisher/yamnet/yamnet-gate.mjs ./publisher/yamnet/yamnet-gate.mjs
COPY public/index.html public/styles.css public/app.js public/favicon.svg ./public/
COPY docker-entrypoint.sh ./docker-entrypoint.sh

# Keep /app code owned by root (read-only for runtime user `node`); only writable data dirs
# are chowned to `node`. Runtime entrypoint also chowns mounted /data before dropping privileges.
RUN sed -i 's/\r$//' /app/docker-entrypoint.sh \
    && chmod 755 /app/docker-entrypoint.sh \
    && printf '%s\n' "${BUILD_TIME:-$(date -u +%Y-%m-%dT%H:%M:%SZ)}" > /app/.build-time \
    && mkdir -p /app/public/data /data \
    && chown -R node:node /app/public/data /data

EXPOSE 3456

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD node -e "fetch('http://127.0.0.1:' + (process.env.PORT || 3456) + '/healthz').then(r => process.exit(r.ok ? 0 : 1)).catch(() => process.exit(1))"

ENTRYPOINT ["/app/docker-entrypoint.sh"]
