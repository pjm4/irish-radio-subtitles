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
    ALLOW_PUBLIC_TRANSCRIBE=false \
    NODE_MAX_OLD_SPACE_MB=96

ARG TARGETARCH

# Install MIT onnxruntime-node, prune non-matching OS/arch binaries, and fetch SHA-256 verified Apache-2.0 YAMNet
COPY publisher/yamnet/package.json publisher/yamnet/package-lock.json ./publisher/yamnet/
COPY publisher/yamnet/download-model.mjs ./publisher/yamnet/download-model.mjs
RUN npm ci --prefix /app/publisher/yamnet --omit=dev --ignore-scripts --no-audit --no-fund \
    && rm -rf \
        /app/publisher/yamnet/node_modules/onnxruntime-node/bin/napi-v6/darwin \
        /app/publisher/yamnet/node_modules/onnxruntime-node/bin/napi-v6/win32 \
    && if [ "${TARGETARCH}" = "arm64" ]; then \
        rm -rf /app/publisher/yamnet/node_modules/onnxruntime-node/bin/napi-v6/linux/x64; \
       else \
        rm -rf /app/publisher/yamnet/node_modules/onnxruntime-node/bin/napi-v6/linux/arm64; \
       fi \
    && node /app/publisher/yamnet/download-model.mjs

COPY LICENSE NOTICE ./
COPY LICENSES ./LICENSES/
COPY server.mjs ad-cache.mjs ./
COPY publisher/hls-publisher.mjs ./publisher/hls-publisher.mjs
COPY publisher/yamnet/yamnet-gate.mjs ./publisher/yamnet/yamnet-gate.mjs
COPY public/index.html public/favicon.svg ./public/
COPY docker-entrypoint.sh ./docker-entrypoint.sh

RUN sed -i 's/\r$//' /app/docker-entrypoint.sh \
    && chmod +x /app/docker-entrypoint.sh \
    && printf '%s\n' "${BUILD_TIME:-$(date -u +%Y-%m-%dT%H:%M:%SZ)}" > /app/.build-time \
    && mkdir -p /app/public/media/live /app/public/data /data \
    && chown -R node:node /app /data

USER node
EXPOSE 3456

ENTRYPOINT ["/app/docker-entrypoint.sh"]
