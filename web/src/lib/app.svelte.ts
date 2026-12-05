import { api, ApiError, OfflineError, type Channel, type SyncLoop, type SyncPlay, type SyncVideoState, type TokenResponse, type User, type Video } from './api';
import { destroy, open } from './db';
import { DEFAULT_FRAME_STEP } from './loop.svelte';
import { speedOf, type Speed } from './speed';
import { Sync, type Elements } from './sync';
import { group, keyOf as trickKey, trickOf, type Group, type Trick } from './tricks';

export type Status = 'loading' | 'signedOut' | 'signedIn';
export type Theme = 'System' | 'Light' | 'Dark';
export type ElementInfo = Elements['elements'][number];

/** A video with what the UI shows next to it. */
export interface Item {
  video: Video;
  channelTitle: string;
  state: SyncVideoState | undefined;
  trick: Trick | null;
}

export interface ElementSummary {
  element: ElementInfo;
  /** Tutorials mentioning it or anything under it. */
  videos: number;
  tricks: number;
}

const nowIso = () => new Date().toISOString();
/** How often to sync while the app is open and visible. */
const SYNC_EVERY_MS = 60_000;

/**
 * The app's state: sign-in, the connection, and the library and the user's own data from the
 * browser's copy (Sync), with the views the screens show. Edits go through Sync's outbox, so
 * they work offline and are sent when the server is back (#27).
 */
class App {
  status = $state<Status>('loading');
  user = $state<User | null>(null);
  offline = $state(false);
  googleClientId = $state<string | null>(null);
  /** Bumped whenever the data changes: everything below derives from it. */
  version = $state(0);
  syncing = $state(false);
  lastSyncAt = $state<number | null>(null);
  expired = $state(false);
  pending = $state(0);
  /** A message for the snackbar. */
  message = $state<string | null>(null);
  sync = $state.raw<Sync | null>(null);
  private timer: ReturnType<typeof setInterval> | null = null;

  async start() {
    api.subscribe(() => { this.offline = api.offline; });
    api.onSignedOut = () => { if (this.status === 'signedIn') void this.lostSignIn(); };
    await this.openData();
    api.open<{ googleClientId?: string | null }>('GET', '/config').then((c) => { this.googleClientId = c.googleClientId ?? null; }).catch(() => {});
    try {
      const t = await api.refresh();
      if (t) await this.signedIn(t, (await this.sync!.getMeta<boolean>('keep')) ?? true);
      else await this.notSignedIn();
    } catch (e) {
      if (!(e instanceof OfflineError)) throw e;
      // The server is down: with "Keep me signed in", open the saved copy (#27).
      const profile = await this.sync!.profile();
      if (profile) {
        this.user = profile;
        this.status = 'signedIn';
      } else this.status = 'signedOut';
    }
    window.addEventListener('online', () => this.syncNow());
    document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') this.syncNow(); });
    this.timer = setInterval(() => { if (document.visibilityState === 'visible') this.syncNow(); }, SYNC_EVERY_MS);
  }

  private async openData() {
    const s = await Sync.load(await open(), api);
    s.onChange(() => this.refreshFromSync());
    this.sync = s;
    this.refreshFromSync();
  }

  private refreshFromSync() {
    const s = this.sync;
    if (!s) return;
    this.syncing = s.syncing;
    this.lastSyncAt = s.lastSyncAt;
    this.expired = s.expired;
    this.pending = s.pendingCount;
    this.version++;
  }

  /** No session on the server. A sign-in that wasn't kept leaves nothing behind (#27). */
  private async notSignedIn() {
    const keep = (await this.sync!.getMeta<boolean>('keep')) ?? true;
    if (!keep) await this.wipe();
    this.status = 'signedOut';
  }

  /** The session ended while signed in (signed out elsewhere, or removed). */
  private async lostSignIn() {
    this.user = null;
    this.status = 'signedOut';
    this.message = 'Signed out. Sign in again to sync.';
  }

  async signIn(idToken: string, keep: boolean) {
    const t = await api.open<TokenResponse>('POST', '/auth/google', {
      idToken, deviceType: 'web', deviceName: deviceName(), keepSignedIn: keep,
    });
    api.accessToken = t.accessToken;
    await this.signedIn(t, keep);
  }

  private async signedIn(t: TokenResponse, keep: boolean) {
    const s = this.sync!;
    // Someone else's copy (a shared computer): start empty.
    const owner = await s.getMeta<string>('owner');
    if (owner && owner !== t.user.id) await this.wipe();
    await this.sync!.setMeta('owner', t.user.id);
    await this.sync!.setMeta('keep', keep);
    await this.sync!.setProfile(keep ? t.user : null);
    this.user = t.user;
    this.status = 'signedIn';
    this.syncNow();
  }

  /** Signs out and deletes the browser's copy, the outbox and cached data (#27). */
  async signOut() {
    try { await api.post('/auth/signout'); } catch { /* offline: the cookie is cleared below anyway */ }
    api.accessToken = null;
    await this.wipe();
    this.user = null;
    this.status = 'signedOut';
  }

  private async wipe() {
    this.sync?.close();
    this.sync = null;
    await destroy();
    await navigator.serviceWorker?.controller?.postMessage({ type: 'clear-data' });
    await this.openData();
  }

  /** Sends edits and fetches changes; quietly does nothing while offline or signed out. */
  async syncNow() {
    const s = this.sync;
    if (!s || this.status !== 'signedIn') return;
    try {
      if (!api.accessToken && !(await api.refresh())) return void this.lostSignIn();
      await s.syncNow();
    } catch (e) {
      if (e instanceof OfflineError) return;
      if (e instanceof ApiError && e.status === 401) return void this.lostSignIn();
      console.warn('Sync failed', e);
    }
  }

  stop() { if (this.timer) clearInterval(this.timer); }

  // ---- Views -------------------------------------------------------------------------------

  /** The user's channels, by title, with their catalog rows once they've arrived. */
  channels = $derived.by(() => {
    void this.version;
    const s = this.sync;
    if (!s) return [];
    return [...s.mine.channels.values()]
      .map((m) => s.catalogChannels.get(m.channelId) ?? ({ id: m.channelId, title: 'Loading…', builtIn: false, importStatus: 'importing', videoCount: 0 } as Channel))
      .sort((a, b) => a.title.localeCompare(b.title));
  });

  aliases = $derived.by(() => {
    void this.version;
    return new Map([...(this.sync?.mine.aliases.values() ?? [])].map((a) => [a.key, a.name]));
  });

  elements = $derived.by(() => {
    void this.version;
    return this.sync?.elements?.elements ?? [];
  });

  private elementByKey = $derived(new Map(this.elements.map((e) => [e.key, e])));

  /** Hidden elements with everything under a hidden type (core's Elements.expand). */
  hidden = $derived.by(() => {
    void this.version;
    const keys = new Set(this.sync?.mine.hiddenElements.keys() ?? []);
    const out = new Set(keys);
    for (const e of this.elements) if (this.ancestors(e.key).some((a) => keys.has(a))) out.add(e.key);
    return out;
  });

  /** Every video of the user's channels, with its state and trick. */
  items = $derived.by(() => {
    void this.version;
    const s = this.sync;
    if (!s) return [] as Item[];
    const followed = s.followedIds();
    const aliases = this.aliases;
    const out: Item[] = [];
    for (const v of s.videos.values()) {
      if (!followed.has(v.channelId)) continue;
      const state = s.mine.videoStates.get(v.id);
      out.push({ video: v, channelTitle: s.catalogChannels.get(v.channelId)?.title ?? '', state, trick: trickOf(v.title, v.trick, state?.userTrick, aliases) });
    }
    out.sort((a, b) => (b.video.publishedAt ?? '').localeCompare(a.video.publishedAt ?? ''));
    return out;
  });

  itemById = $derived(new Map(this.items.map((i) => [i.video.id, i])));

  isTutorial = (i: Item) => (i.state?.userKind ?? i.video.kind) === 'tutorial';
  isHidden = (i: Item) => this.hidden.size > 0 && (i.video.elements ?? []).some((e) => this.hidden.has(e.element));

  /** Tutorials, newest first, without hidden elements: the Tricks tab's Videos view. */
  tutorials = $derived(this.items.filter((i) => this.isTutorial(i) && !this.isHidden(i)));

  tricks = $derived(group(this.tutorials, (i) => i.trick));

  trickByKey = $derived(new Map<string, Group<Item>>(this.tricks.groups.map((g) => [g.key, g])));

  /** The Elements view: each top-level element with what's under it (hidden ones left out). */
  elementSummary = $derived.by(() => {
    const counts = new Map<string, { videos: Set<string>; tricks: Set<string> }>();
    for (const i of this.tutorials) {
      for (const m of i.video.elements ?? []) {
        for (const k of [m.element, ...this.ancestors(m.element)]) {
          const c = counts.get(k) ?? { videos: new Set(), tricks: new Set() };
          c.videos.add(i.video.id);
          if (i.trick) c.tricks.add(trickKey(i.trick));
          counts.set(k, c);
        }
      }
    }
    return this.elements
      .filter((e) => !e.type && counts.has(e.key))
      .map((e) => ({ element: e, videos: counts.get(e.key)!.videos.size, tricks: counts.get(e.key)!.tricks.size }) satisfies ElementSummary);
  });

  favorites = $derived(this.items.filter((i) => i.state?.favorite));

  /** Watched videos, latest first; ones the catalog no longer has show as unavailable. */
  history = $derived.by(() => {
    void this.version;
    const s = this.sync;
    if (!s) return [];
    return [...s.mine.videoStates.values()]
      .filter((st) => st.lastPlayedAt)
      .sort((a, b) => b.lastPlayedAt!.localeCompare(a.lastPlayedAt!))
      .map((st) => ({ state: st, item: this.itemById.get(st.videoId) }));
  });

  /** Saved loops, last used first. */
  recentLoops = $derived.by(() => {
    void this.version;
    return [...(this.sync?.mine.loops.values() ?? [])].sort((a, b) => (b.lastUsedAt ?? b.createdAt).localeCompare(a.lastUsedAt ?? a.createdAt));
  });

  loopsFor(videoId: string): SyncLoop[] {
    void this.version;
    return [...(this.sync?.mine.loops.values() ?? [])].filter((l) => l.videoId === videoId).sort((a, b) => a.startSec - b.startSec);
  }

  element(key: string) { return this.elementByKey.get(key); }

  ancestors(key: string): string[] {
    const out: string[] = [];
    let t = this.elementByKey.get(key)?.type;
    while (t && !out.includes(t)) { out.push(t); t = this.elementByKey.get(t)?.type; }
    return out;
  }

  descendants(key: string): ElementInfo[] {
    return this.elements.filter((e) => this.ancestors(e.key).includes(key));
  }

  /** Tutorials mentioning an element or anything under it. */
  itemsWithElement(key: string): Item[] {
    return this.tutorials.filter((i) => (i.video.elements ?? []).some((m) => m.element === key || this.ancestors(m.element).includes(key)));
  }

  // ---- Settings ----------------------------------------------------------------------------

  private setting(key: string): string | null {
    void this.version;
    return this.sync?.mine.settings.get(key)?.value ?? null;
  }

  get theme(): Theme { return (this.setting('theme') as Theme | null) ?? 'System'; }
  get defaultSpeed(): Speed | null { return speedOf(this.setting('default_speed')); }
  get frameStep(): number { return Number(this.setting('frame_step')) || DEFAULT_FRAME_STEP; }
  get keepHistory(): boolean { return this.setting('keep_history') !== 'false'; }

  async setSetting(key: string, value: string | null) {
    await this.sync?.edit('settings', { key: key as 'theme', value, updatedAt: nowIso() });
  }

  async setHidden(keys: Set<string>) {
    const s = this.sync;
    if (!s) return;
    const now = nowIso();
    for (const k of keys) if (!s.mine.hiddenElements.has(k)) await s.edit('hiddenElements', { element: k, deleted: false, updatedAt: now });
    for (const k of [...s.mine.hiddenElements.keys()]) if (!keys.has(k)) await s.edit('hiddenElements', { element: k, deleted: true, updatedAt: now });
  }

  // ---- Edits -------------------------------------------------------------------------------

  private stateOf(videoId: string): SyncVideoState {
    return this.sync?.mine.videoStates.get(videoId) ?? { videoId, favorite: false, updatedAt: nowIso() };
  }

  private async editState(videoId: string, change: Partial<SyncVideoState>) {
    await this.sync?.edit('videoStates', { ...this.stateOf(videoId), ...change, videoId, updatedAt: nowIso() });
  }

  toggleFavorite(videoId: string) { return this.editState(videoId, { favorite: !this.stateOf(videoId).favorite }); }
  setResume(videoId: string, sec: number | null) { return this.editState(videoId, { resumeSec: sec }); }
  markPlayed(videoId: string) {
    return this.editState(videoId, this.keepHistory ? { lastPlayedAt: nowIso() } : {});
  }
  setUserTrick(videoId: string, trick: string | null) { return this.editState(videoId, { userTrick: trick }); }
  setUserKind(videoId: string, kind: 'tutorial' | 'other' | null) { return this.editState(videoId, { userKind: kind }); }

  /** Renames a trick everywhere (an alias by key, so later videos follow). */
  async renameTrick(key: string, name: string) {
    await this.sync?.edit('aliases', { key, name, deleted: false, updatedAt: nowIso() });
  }

  async saveLoop(loop: Omit<SyncLoop, 'id' | 'createdAt' | 'updatedAt' | 'deleted'> & { id?: string }) {
    const now = nowIso();
    const existing = loop.id ? this.sync?.mine.loops.get(loop.id) : undefined;
    const row: SyncLoop = { ...existing, ...loop, id: loop.id ?? crypto.randomUUID(), createdAt: existing?.createdAt ?? now, updatedAt: now, deleted: false } as SyncLoop;
    await this.sync?.edit('loops', row);
    return row;
  }

  async deleteLoop(id: string) {
    const l = this.sync?.mine.loops.get(id);
    if (l) await this.sync?.edit('loops', { ...l, deleted: true, updatedAt: nowIso() });
  }

  async markLoopUsed(id: string, rate: string) {
    const l = this.sync?.mine.loops.get(id);
    if (l) await this.sync?.edit('loops', { ...l, lastRate: rate, lastUsedAt: nowIso(), updatedAt: nowIso() });
  }

  /** One viewing for the history (#19); nothing while history is off. */
  async recordPlay(play: Omit<SyncPlay, 'updatedAt'>) {
    if (!this.keepHistory) return;
    await this.sync?.edit('history', { ...play, updatedAt: nowIso() });
  }

  /** Takes one video, or every video, out of the history; resume points stay. Works offline. */
  async clearHistory(videoId?: string) {
    const s = this.sync;
    if (!s) return;
    const now = nowIso();
    for (const p of [...s.mine.history.values()]) if (!videoId || p.videoId === videoId) await s.edit('history', { ...p, deleted: true, updatedAt: now });
    for (const st of [...s.mine.videoStates.values()]) if (st.lastPlayedAt && (!videoId || st.videoId === videoId)) await s.edit('videoStates', { ...st, lastPlayedAt: null, updatedAt: now });
  }

  async unfollow(channelId: string) {
    await this.sync?.edit('channels', { channelId, deleted: true, updatedAt: nowIso() });
  }

  toast(message: string) { this.message = message; }
}

/** "Firefox on Windows", for the devices list (the server falls back to the User-Agent too). */
function deviceName(): string {
  const ua = navigator.userAgent;
  const browser = /Edg\//.test(ua) ? 'Edge' : /Firefox\//.test(ua) ? 'Firefox' : /Chrome\//.test(ua) ? 'Chrome' : /Safari\//.test(ua) ? 'Safari' : 'Browser';
  const os = /Windows/.test(ua) ? 'Windows' : /Android/.test(ua) ? 'Android' : /iPhone|iPad/.test(ua) ? 'iOS' : /Mac OS/.test(ua) ? 'macOS' : /Linux/.test(ua) ? 'Linux' : '';
  return os ? `${browser} on ${os}` : browser;
}

export const app = new App();
