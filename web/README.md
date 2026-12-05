# web

The Revolutions web app (#27): a Svelte 5 single-page app styled with Material 3, so it looks and works like the Android app. It has its own `package.json`, outside the Gradle build. It's deployed, never published as a GitHub Release (see [docs/SIDELOADING.md](../docs/SIDELOADING.md#for-maintainers-how-releases-are-made)). Hosting and the fallback Worker are in [docs/SERVER.md](../docs/SERVER.md#the-web-app-and-the-fallback-27).

```sh
npm ci
npm run dev        # http://localhost:5173, with /api proxied to a server on localhost:8080
npm test           # vitest: logic, sync engine, fallback Worker
npm run build      # types from the server's openapi.yaml, svelte-check, tsc for the workers, vite
```

Sign-in needs `GOOGLE_WEB_CLIENT_ID` on the server (#32). The app reads it from `GET /config`.

## What's where

| Path | What |
|---|---|
| `src/App.svelte` | The shell: navigation rail (wide screens) or bottom bar (phones), routes, offline banner |
| `src/screens/` | One file per screen: Tricks, trick and element pages, Channels, Add channel, Favorites, History, Player, Settings, Admin, Sign in |
| `src/components/player/` | The player's controls, panel (loops, sections, elements), speed picker and save-loop dialog |
| `src/lib/api.ts` | The API client: access token in memory only, refresh through the `HttpOnly` cookie, offline detection |
| `src/lib/api-types.ts` | Generated from `server/src/main/resources/openapi.yaml` by `npm run gen` (not committed) |
| `src/lib/db.ts`, `src/lib/sync.ts` | The browser's copy in IndexedDB, the outbox, and the sync with `/library` and `/me/sync` |
| `src/lib/app.svelte.ts` | App state: sign-in, the derived library views, and every edit |
| `src/lib/loop.svelte.ts` | Revolution (A–B looping) and frame stepping, ported from the app's `LoopController` |
| `src/lib/tricks.ts` | Trick keys, names and grouping, checked against core's fixtures (`core/src/test/resources/trick-fixtures.json`) |
| `src/sw.ts` | The service worker: precaches the app shell, never caches `/api` |
| `worker/` | The Cloudflare Worker that serves this same build when the Oracle host is down (`wrangler.toml`) |

## Layout

- **Phones** (under 700px wide): bottom navigation. The player's panel is a sheet you pull up over the page, as in the app.
- **Wider screens:** a navigation rail. The player's panel always shows below the video. Full screen keeps the panel: scroll down to reach it. Keys: space play/pause, ← → 5 seconds, `,` `.` frames, R Revolution, A and B set the points, F full screen, M mirror.

## Offline

- **The browser's copy:** IndexedDB holds the library for the user's channels and all their own data. The catalog part is dropped after 7 days without a sync (`EXPIRY_MS`); loops and other edits are kept. Only the newest 500 plays are kept (`HISTORY_KEEP`).
- **Edits** go to IndexedDB and an outbox first, then to `POST /me/sync`. They merge as the server does: the newest `updatedAt` wins, and deletes of loops and history stick.
- **Server unreachable** (a network error, the Worker's `X-Served-By: fallback`, 502, 504 or 530): the banner shows and the actions that need the server are greyed out. With "Keep me signed in", the app still opens to the saved copy.
- **Signing out** deletes IndexedDB and the outbox, warning first if edits haven't been sent. A sign-in without "Keep me signed in" is wiped the next time the browser opens.
