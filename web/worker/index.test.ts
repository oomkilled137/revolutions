// @vitest-environment node
import { describe, expect, it, vi } from 'vitest';
import { handle, type Env } from './index';

const env: Env = { ASSETS: { fetch: async () => new Response('<title>Revolutions</title>', { status: 200, headers: { 'Content-Type': 'text/html' } }) } };
const req = (path: string, method = 'GET') => new Request(`https://app.example.com${path}`, { method });
const answer = (status: number) => (async () => new Response('origin', { status })) as unknown as typeof fetch;

describe('fallback Worker', () => {
  it('passes the origin through when it answers', async () => {
    const r = await handle(req('/'), env, answer(200));
    expect(await r.text()).toBe('origin');
    expect(r.headers.get('X-Served-By')).toBeNull();
  });

  it("passes the app's own errors through", async () => {
    expect((await handle(req('/api/me'), env, answer(500))).status).toBe(500);
    expect((await handle(req('/api/me'), env, answer(503))).status).toBe(503);
    expect((await handle(req('/api/me'), env, answer(401))).status).toBe(401);
  });

  it('serves the build when the tunnel is down', async () => {
    for (const status of [502, 530, 522]) {
      const r = await handle(req('/watch/abc'), env, answer(status));
      expect(await r.text()).toContain('Revolutions');
      expect(r.headers.get('X-Served-By')).toBe('fallback');
      expect(r.headers.get('Cache-Control')).toBe('no-store');
    }
  });

  it('answers /api with a 503 the app reads as offline', async () => {
    const r = await handle(req('/api/me/sync', 'POST'), env, answer(530));
    expect(r.status).toBe(503);
    expect(r.headers.get('X-Served-By')).toBe('fallback');
    expect(await r.json()).toMatchObject({ error: 'offline' });
  });

  it('falls back when the origin is too slow or unreachable', async () => {
    vi.useFakeTimers();
    const hang = ((_: Request, init: RequestInit) => new Promise((_, reject) => init.signal!.addEventListener('abort', () => reject(new Error('aborted'))))) as unknown as typeof fetch;
    const p = handle(req('/'), env, hang);
    await vi.advanceTimersByTimeAsync(4_000);
    expect((await p).headers.get('X-Served-By')).toBe('fallback');
    vi.useRealTimers();
    const refused = (async () => { throw new TypeError('connection refused'); }) as unknown as typeof fetch;
    expect((await handle(req('/api/health'), env, refused)).status).toBe(503);
  });
});
