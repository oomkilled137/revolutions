import { describe, expect, it } from 'vitest';
import { Api, ApiError, OfflineError } from './api';

type Handler = (url: string, init: RequestInit) => Response | Promise<Response>;

const json = (status: number, body: unknown, headers: Record<string, string> = {}) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...headers } });

function client(handler: Handler) {
  const calls: string[] = [];
  const api = new Api('/api', (async (url: string, init: RequestInit) => {
    calls.push(`${init.method} ${url} ${(init.headers as Record<string, string>).Authorization ?? '-'}`);
    return handler(url, init);
  }) as typeof fetch);
  return { api, calls };
}

const token = (t: string) => ({ accessToken: t, expiresIn: 900, user: { id: '1', email: 'a@b.c', name: 'A', role: 'user' } });

describe('Api', () => {
  it('refreshes once on a 401 and retries with the new token', async () => {
    const { api, calls } = client((url, init) => {
      if (url === '/api/auth/refresh') return json(200, token('new'));
      const auth = (init.headers as Record<string, string>).Authorization;
      return auth === 'Bearer new' ? json(200, { ok: true }) : json(401, { error: 'unauthorized' });
    });
    api.accessToken = 'old';
    expect(await api.get('/me')).toEqual({ ok: true });
    expect(calls).toEqual(['GET /api/me Bearer old', 'POST /api/auth/refresh -', 'GET /api/me Bearer new']);
  });

  it('shares one refresh between requests that fail together', async () => {
    let refreshes = 0;
    const { api } = client((url, init) => {
      if (url === '/api/auth/refresh') { refreshes++; return json(200, token('new')); }
      return (init.headers as Record<string, string>).Authorization === 'Bearer new' ? json(200, {}) : json(401, {});
    });
    await Promise.all([api.get('/a'), api.get('/b'), api.get('/c')]);
    expect(refreshes).toBe(1);
  });

  it('retries a refresh that raced another tab (409)', async () => {
    let n = 0;
    const { api } = client(() => (++n === 1 ? json(409, { error: 'refresh_retry' }) : json(200, token('t'))));
    expect((await api.refresh())?.accessToken).toBe('t');
  });

  it('signs out when the refresh is refused', async () => {
    let signedOut = false;
    const { api } = client(() => json(401, { error: 'signed_out', message: 'Signed out.' }));
    api.onSignedOut = () => { signedOut = true; };
    await expect(api.get('/me')).rejects.toBeInstanceOf(ApiError);
    expect(signedOut).toBe(true);
  });

  it.each([
    ['a network error', () => { throw new TypeError('Failed to fetch'); }],
    ["the Worker's fallback", () => json(503, { error: 'offline' }, { 'X-Served-By': 'fallback' })],
    ['a tunnel error', () => new Response('', { status: 530 })],
    ['a static host answering with the app', () => new Response('<!doctype html>', { status: 200, headers: { 'Content-Type': 'text/html' } })],
  ])('treats %s as offline', async (_, handler) => {
    const { api } = client(handler as Handler);
    let changes = 0;
    api.subscribe(() => changes++);
    await expect(api.get('/library')).rejects.toBeInstanceOf(OfflineError);
    expect(api.offline).toBe(true);
    expect(changes).toBe(1);
  });

  it('reports server errors with their code', async () => {
    const { api } = client(() => json(429, { error: 'quota_exceeded', message: 'Out of quota.' }));
    await expect(api.post('/channels', {})).rejects.toMatchObject({ status: 429, code: 'quota_exceeded', message: 'Out of quota.' });
    expect(api.offline).toBe(false);
  });
});
