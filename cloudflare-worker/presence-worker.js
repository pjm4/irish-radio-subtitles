/**
 * Optional free Cloudflare Worker for Android/web listener heartbeats.
 * Lets an outbound-only publisher sleep (0 ABAIR/Gemini tokens) when 0 listeners are active.
 *
 * Bindings & Secrets:
 *   - KV namespace `PRESENCE_KV` (free tier: 100k reads/day, 1k writes/day)
 *   - Optional secret `APP_SECRET`: when set, requires matching `X-App-Secret` header on all routes
 *   - Optional var `ALLOWED_ORIGIN`: restricts CORS `Access-Control-Allow-Origin` (defaults to `*`)
 *
 * Note: Uses a single global KV key (intended for personal/single-listener or authenticated setups).
 *
 * Endpoints:
 *   POST /ping   -> marks listener activity (throttled KV write at most once per 20s)
 *   GET  /status -> returns { activeListeners, lastSeenMs } for the publisher
 */
function timingSafeEqualStr(a, b) {
  if (!a || !b || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const allowedOrigin = String(env.ALLOWED_ORIGIN || "*").trim() || "*";
    const corsHeaders = {
      "Access-Control-Allow-Origin": allowedOrigin,
      "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type, X-App-Secret",
    };

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders });
    }

    const expectedSecret = String(env.APP_SECRET || "").trim();
    if (expectedSecret) {
      const supplied = String(request.headers.get("X-App-Secret") || "").trim();
      if (!timingSafeEqualStr(supplied, expectedSecret)) {
        return Response.json(
          { error: "Unauthorized: missing or invalid X-App-Secret" },
          { status: 401, headers: corsHeaders }
        );
      }
    }

    const KEY = "live_last_ping_ms";
    const ACTIVE_WINDOW_MS = 45_000;
    const WRITE_THROTTLE_MS = 20_000;

    if (request.method === "POST" && url.pathname === "/ping") {
      if (url.searchParams.get("stop") === "1") {
        // Avoid redundant KV deletes when already stopped to preserve free-tier KV write quota
        const existing = await env.PRESENCE_KV.get(KEY);
        if (existing) {
          await env.PRESENCE_KV.delete(KEY);
        }
        return Response.json({ ok: true, activeListeners: 0, lastSeenMs: 0 }, { headers: corsHeaders });
      }
      const now = Date.now();
      const prev = Number((await env.PRESENCE_KV.get(KEY)) || 0);
      if (now - prev >= WRITE_THROTTLE_MS) {
        await env.PRESENCE_KV.put(KEY, String(now), { expirationTtl: 120 });
      }
      return Response.json({ ok: true, activeListeners: 1, lastSeenMs: Math.max(prev, now) }, { headers: corsHeaders });
    }

    if (request.method === "GET" && (url.pathname === "/status" || url.pathname === "/")) {
      const lastSeenMs = Number((await env.PRESENCE_KV.get(KEY)) || 0);
      const isActive = lastSeenMs > 0 && Date.now() - lastSeenMs < ACTIVE_WINDOW_MS;
      return Response.json(
        {
          activeListeners: isActive ? 1 : 0,
          lastSeenMs,
        },
        {
          headers: {
            ...corsHeaders,
            "Cache-Control": "no-store",
          },
        }
      );
    }

    return new Response("Not found", { status: 404, headers: corsHeaders });
  },
};
