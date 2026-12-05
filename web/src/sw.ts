export {};
// The app shell works offline: the built files are cached under the build's version, every
// navigation falls back to the cached page, and /api is never cached (the browser's IndexedDB
// holds the data, and it's wiped on sign-out).
declare const self: ServiceWorkerGlobalScope;
declare const __SHELL__: string[];
declare const __VERSION__: string;

const CACHE = `shell-${__VERSION__}`;

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll([...new Set(['/', ...__SHELL__])])).then(() => self.skipWaiting()));
});

self.addEventListener('activate', (e) => {
  e.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener('fetch', (e) => {
  const url = new URL(e.request.url);
  if (e.request.method !== 'GET' || url.origin !== self.location.origin || url.pathname.startsWith('/api/')) return;
  if (e.request.mode === 'navigate') {
    // The network first, so a new deploy shows at once; the cached page when it's unreachable.
    e.respondWith(fetch(e.request).catch(async () => (await caches.match('/', { cacheName: CACHE })) ?? Response.error()));
    return;
  }
  e.respondWith(caches.match(e.request, { cacheName: CACHE }).then((hit) => hit ?? fetch(e.request)));
});

self.addEventListener('message', (e) => {
  // Sign-out: drop every cache but the app shell, which holds nothing of the user's (their data
  // is in IndexedDB, which the page deletes), so the app still opens offline for the next person.
  if (e.data?.type === 'clear-data') {
    e.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k)))));
  }
});
