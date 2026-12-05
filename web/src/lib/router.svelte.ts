/**
 * A small path router: real URLs (/watch/abc, /trick/1A%7Ctrapeze) so links, the back button,
 * refreshes and deep links work; Caddy and the Worker serve index.html for any path (#27).
 */
class Router {
  path = $state(location.pathname);
  query = $state(new URLSearchParams(location.search));

  /** In-app pages behind this one, so Back can leave the app's history alone when there are none. */
  private depth = 0;

  constructor() {
    addEventListener('popstate', () => { this.depth = Math.max(0, this.depth - 1); this.sync(); });
  }

  private sync() {
    this.path = location.pathname;
    this.query = new URLSearchParams(location.search);
  }

  go(to: string, replace = false) {
    if (to === location.pathname + location.search) return;
    if (replace) history.replaceState(null, '', to);
    else { history.pushState(null, '', to); this.depth++; }
    this.sync();
    if (!replace) scrollTo(0, 0);
  }

  back(fallback = '/') {
    if (this.depth > 0) history.back();
    else this.go(fallback, true);
  }

  /** The path's parts after a prefix: match('/watch/') on /watch/abc gives ['abc']. */
  match(prefix: string): string[] | null {
    if (!this.path.startsWith(prefix)) return null;
    return this.path.slice(prefix.length).split('/').filter(Boolean).map(decodeURIComponent);
  }
}

export const router = new Router();

/** Click handler for <a href>: navigates in the app unless a modifier asks for a new tab. */
export function link(e: MouseEvent) {
  const a = e.currentTarget as HTMLAnchorElement;
  if (e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey || a.target) return;
  e.preventDefault();
  router.go(a.getAttribute('href')!);
}

export const watchUrl = (videoId: string, opts: { loop?: string; t?: number } = {}) => {
  const q = new URLSearchParams();
  if (opts.loop) q.set('loop', opts.loop);
  if (opts.t) q.set('t', String(Math.floor(opts.t)));
  const s = q.toString();
  return `/watch/${encodeURIComponent(videoId)}${s ? '?' + s : ''}`;
};
export const trickUrl = (key: string) => `/trick/${encodeURIComponent(key)}`;
export const elementUrl = (key: string) => `/element/${encodeURIComponent(key)}`;
export const channelUrl = (id: string) => `/channels/${encodeURIComponent(id)}`;
