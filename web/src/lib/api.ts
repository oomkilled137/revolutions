import type { components } from './api-types';

/** The API's types, generated from the server's openapi.yaml (npm run gen). */
export type Schemas = components['schemas'];
export type User = Schemas['User'];
export type TokenResponse = Schemas['TokenResponse'];
export type Channel = Schemas['Channel'];
export type Video = Schemas['Video'];
export type LibraryPage = Schemas['LibraryPage'];
export type SyncPage = Schemas['SyncPage'];
export type SyncChanges = Schemas['SyncChanges'];
export type SyncResult = Schemas['SyncResult'];
export type SyncLoop = Schemas['SyncLoop'];
export type SyncPlay = Schemas['SyncPlay'];
export type SyncVideoState = Schemas['SyncVideoState'];
export type SyncChannel = Schemas['SyncChannel'];
export type SyncAlias = Schemas['SyncAlias'];
export type SyncHiddenElement = Schemas['SyncHiddenElement'];
export type SyncSetting = Schemas['SyncSetting'];

/** The server can't be reached: the network, the tunnel, or the fallback Worker said so (#27). */
export class OfflineError extends Error {
  constructor(message = "Can't reach the server.") {
    super(message);
    this.name = 'OfflineError';
  }
}

/** The server answered with an error: `{"error": "<code>", "message": "..."}`. */
export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string) {
    super(message);
    this.name = 'ApiError';
  }
}

export interface Connection {
  /** Last request failed for want of the server. */
  offline: boolean;
}

/** Listeners for connection and sign-in changes (the app's stores subscribe). */
type Listener = () => void;

/**
 * The API client. The web app talks to the server at /api on its own origin (the web container,
 * or the Worker in front of it, proxies it), so the refresh cookie works with no CORS. The access
 * token lives only in memory; on a 401 it refreshes once (the cookie) and retries.
 */
export class Api {
  accessToken: string | null = null;
  offline = false;
  private refreshing: Promise<TokenResponse | null> | null = null;
  private listeners = new Set<Listener>();
  /** Called when the server says we're signed out (refresh failed). */
  onSignedOut: () => void = () => {};

  constructor(private base = '/api', private fetchFn: typeof fetch = (...a) => fetch(...a)) {}

  subscribe(l: Listener): () => void {
    this.listeners.add(l);
    return () => this.listeners.delete(l);
  }

  private setOffline(offline: boolean) {
    if (this.offline === offline) return;
    this.offline = offline;
    this.listeners.forEach((l) => l());
  }

  /** One request, without the refresh-and-retry. */
  private async send(method: string, path: string, body?: unknown, auth = true): Promise<Response> {
    const headers: Record<string, string> = { Accept: 'application/json' };
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    if (auth && this.accessToken) headers.Authorization = `Bearer ${this.accessToken}`;
    let r: Response;
    try {
      r = await this.fetchFn(this.base + path, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        credentials: 'same-origin',
        cache: 'no-store',
      });
    } catch {
      this.setOffline(true);
      throw new OfflineError();
    }
    // The Worker's fallback (503 with X-Served-By), a tunnel that's down (502, 504, 530), or a
    // static host answering /api with the app's index.html: all mean the API isn't there.
    const fallback = r.headers.get('X-Served-By') === 'fallback';
    const html = (r.headers.get('Content-Type') ?? '').startsWith('text/html');
    if (fallback || html || r.status === 502 || r.status === 504 || r.status === 530) {
      this.setOffline(true);
      throw new OfflineError();
    }
    this.setOffline(false);
    return r;
  }

  private static async error(r: Response): Promise<ApiError> {
    try {
      const e = await r.json();
      return new ApiError(r.status, e.error ?? 'error', e.message ?? e.error ?? r.statusText);
    } catch {
      return new ApiError(r.status, 'error', r.statusText || `HTTP ${r.status}`);
    }
  }

  /** Swaps the refresh cookie for a new access token; null if signed out. One at a time. */
  refresh(): Promise<TokenResponse | null> {
    this.refreshing ??= (async () => {
      try {
        for (let attempt = 0; attempt < 3; attempt++) {
          const r = await this.send('POST', '/auth/refresh', {}, false);
          if (r.ok) {
            const t = (await r.json()) as TokenResponse;
            this.accessToken = t.accessToken;
            return t;
          }
          // Another tab refreshed at the same moment: its new cookie is already set (#22).
          if (r.status === 409) {
            await new Promise((res) => setTimeout(res, 300));
            continue;
          }
          if (r.status === 401 || r.status === 400) {
            this.accessToken = null;
            return null;
          }
          throw await Api.error(r);
        }
        return null;
      } finally {
        this.refreshing = null;
      }
    })();
    return this.refreshing;
  }

  /** A request with the access token; on 401 it refreshes once and retries. */
  async request<T>(method: string, path: string, body?: unknown): Promise<T> {
    let r = await this.send(method, path, body);
    if (r.status === 401) {
      const t = await this.refresh();
      if (!t) {
        this.onSignedOut();
        throw await Api.error(r);
      }
      r = await this.send(method, path, body);
    }
    if (!r.ok) throw await Api.error(r);
    if (r.status === 204) return undefined as T;
    return (await r.json()) as T;
  }

  get<T>(path: string) { return this.request<T>('GET', path); }
  post<T>(path: string, body: unknown = {}) { return this.request<T>('POST', path, body); }
  patch<T>(path: string, body: unknown) { return this.request<T>('PATCH', path, body); }
  delete<T = void>(path: string, body?: unknown) { return this.request<T>('DELETE', path, body); }

  /** Requests that need no sign-in (config, sign-in itself). */
  async open<T>(method: string, path: string, body?: unknown): Promise<T> {
    const r = await this.send(method, path, body, false);
    if (!r.ok) throw await Api.error(r);
    return (await r.json()) as T;
  }
}

export const api = new Api();
