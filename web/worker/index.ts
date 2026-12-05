/**
 * The fallback Worker on app.<domain>/* (#27). Each request goes to the Oracle origin through
 * the tunnel; if the origin doesn't answer in time or answers with a "host is down" error:
 *   - pages and assets come from the Worker's own copy of the build (the same dist/ the web
 *     image holds), so the app still opens and runs on what the browser has cached
 *   - /api/* gets a 503 JSON error, which puts the app in offline mode (web/src/lib/api.ts)
 * Either way the response carries X-Served-By: fallback, for the app and for logs.
 */
export interface Env {
  ASSETS: { fetch(request: Request): Promise<Response> };
}

/** How long to wait for the origin's response headers before falling back. */
export const PAGE_TIMEOUT_MS = 4_000;
export const API_TIMEOUT_MS = 15_000;

/** Statuses that mean the host or the tunnel is down, not that the app answered with an error. */
const DOWN = new Set([502, 504, 520, 521, 522, 523, 524, 525, 526, 527, 530]);

export async function origin(request: Request, timeoutMs: number, fetcher: typeof fetch = fetch): Promise<Response | null> {
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), timeoutMs);
  try {
    const res = await fetcher(request, { signal: abort.signal });
    return DOWN.has(res.status) ? null : res;
  } catch {
    return null;
  } finally {
    // Only the wait for headers is timed: a long body (a big library page) streams on.
    clearTimeout(timer);
  }
}

export function apiDown(): Response {
  return new Response(JSON.stringify({ error: 'offline', message: "Can't reach the server." }), {
    status: 503,
    headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Served-By': 'fallback' },
  });
}

export async function handle(request: Request, env: Env, fetcher: typeof fetch = fetch): Promise<Response> {
  const api = new URL(request.url).pathname.startsWith('/api/');
  const res = await origin(request, api ? API_TIMEOUT_MS : PAGE_TIMEOUT_MS, fetcher);
  if (res) return res;
  if (api || (request.method !== 'GET' && request.method !== 'HEAD')) return apiDown();
  const asset = await env.ASSETS.fetch(request);
  const out = new Response(asset.body, asset);
  out.headers.set('X-Served-By', 'fallback');
  // Never let the edge or the browser keep a fallback copy of the page as if it were the origin's.
  if (!new URL(request.url).pathname.startsWith('/assets/')) out.headers.set('Cache-Control', 'no-store');
  return out;
}

export default { fetch: (request: Request, env: Env) => handle(request, env) };
