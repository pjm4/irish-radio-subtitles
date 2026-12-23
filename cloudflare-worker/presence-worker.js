/**
 * Optional free Cloudflare Worker for Android/web listener heartbeats.
 * Lets an outbound-only publisher sleep (0 ABAIR/Gemini tokens) when 0 listeners are active.
 *
 * Bindings & Secrets:
 *   - KV namespace `PRESENCE_KV` (free tier: 100k reads/day, 1k writes/day)
 *   - Secret `APP_SECRET`: required by default (`X-App-Secret` header on all routes).
 *     Set `ALLOW_PUBLIC_PRESENCE = "true"` ONLY if you intentionally want unauthenticated access.
 *   - Optional var `ALLOWED_ORIGIN`: restricts CORS `Access-Control-Allow-Origin` (defaults to none)
 *
 * Note: Uses a single global KV key (intended for personal/single-listener or authenticated setups).
 *
 * Endpoints:
 *   POST /ping   -> marks listener activity (throttled KV write at most once per 40s)
 *   GET  /status -> returns { activeListeners, lastSeenMs } for the publisher
 */
async function timingSafeEqualStr(a, b) {
  if (!a || !b) return false;
  const enc = new TextEncoder();
  const [hashA, hashB] = await Promise.all([
    crypto.subtle.digest("SHA-256", enc.encode(a)),
    crypto.subtle.digest("SHA-256", enc.encode(b)),
  ]);
  if (typeof crypto.subtle.timingSafeEqual === "function") {
    return crypto.subtle.timingSafeEqual(hashA, hashB);
  }
  const viewA = new Uint8Array(hashA);
  const viewB = new Uint8Array(hashB);
  let diff = 0;
  for (let i = 0; i < viewA.length; i++) {
    diff |= viewA[i] ^ viewB[i];
  }
  return diff === 0;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const allowedOrigin = String(env.ALLOWED_ORIGIN || "").trim();
    const corsHeaders = {
      ...(allowedOrigin ? { "Access-Control-Allow-Origin": allowedOrigin } : {}),
      "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type, X-App-Secret",
    };

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders });
    }

    if (!env.PRESENCE_KV) {
      return Response.json(
        { error: "Worker misconfigured: PRESENCE_KV namespace binding is missing" },
        { status: 503, headers: corsHeaders }
      );
    }

    const expectedSecret = String(env.APP_SECRET || "").trim();
    const allowPublic = String(env.ALLOW_PUBLIC_PRESENCE || "").trim().toLowerCase() === "true";
    if (!expectedSecret && !allowPublic) {
      return Response.json(
        { error: "Worker misconfigured: set APP_SECRET (or ALLOW_PUBLIC_PRESENCE=true)" },
        { status: 503, headers: corsHeaders }
      );
    }
    if (expectedSecret) {
      const supplied = String(request.headers.get("X-App-Secret") || "").trim();
      if (!(await timingSafeEqualStr(supplied, expectedSecret))) {
        return Response.json(
          { error: "Unauthorized: missing or invalid X-App-Secret" },
          { status: 401, headers: corsHeaders }
        );
      }
    }

    const KEY = "live_last_ping_ms";
    const ACTIVE_WINDOW_MS = 90_000;
    const WRITE_THROTTLE_MS = 40_000;
    const STOP_MIN_AGE_MS = 10_000;

    if (request.method === "POST" && url.pathname === "/ping") {
      const now = Date.now();
      if (url.searchParams.get("stop") === "1") {
        // Throttle stop deletes so alternating ping/stop cannot bypass the 1k/day KV write quota
        const prev = Number((await env.PRESENCE_KV.get(KEY)) || 0);
        if (prev > 0 && now - prev >= STOP_MIN_AGE_MS) {
          await env.PRESENCE_KV.delete(KEY);
          return Response.json({ ok: true, activeListeners: 0, lastSeenMs: 0 }, { headers: corsHeaders });
        }
        return Response.json(
          { ok: true, throttled: prev > 0, activeListeners: prev > 0 && now - prev < ACTIVE_WINDOW_MS ? 1 : 0, lastSeenMs: prev },
          { headers: corsHeaders }
        );
      }
      const prev = Number((await env.PRESENCE_KV.get(KEY)) || 0);
      if (now - prev >= WRITE_THROTTLE_MS) {
        await env.PRESENCE_KV.put(KEY, String(now), { expirationTtl: 180 });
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
