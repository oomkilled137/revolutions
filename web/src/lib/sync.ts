import { ApiError, OfflineError, type Api, type Channel, type LibraryPage, type Schemas, type SyncChanges, type SyncPage, type SyncResult, type User, type Video } from './api';
import { KEY, KINDS, STORE, keyOf, type DB, type Kind, type Mine, type OutboxEntry } from './db';

/** Cached YouTube data is dropped after this long without a successful sync (#27, #46). */
export const EXPIRY_MS = 7 * 24 * 60 * 60 * 1000;
/** Edits are sent this long after the last one, so a burst goes in one request. */
const FLUSH_DELAY_MS = 800;
/** The server takes at most 5000 changes per request (UserStore.MAX_CHANGES). */
const MAX_PUSH = 5000;
/** The browser keeps only this many recent plays; the server keeps them all (#27: short-term cache). */
export const HISTORY_KEEP = 500;

export type Elements = Schemas['Elements'];
export type Rejected = SyncResult['rejected'][number];

/** Loops and history entries stay deleted once deleted (#25); other kinds can come back. */
const STICKY_DELETE: Kind[] = ['loops', 'history'];

const time = (iso: string | null | undefined) => (iso ? Date.parse(iso) : 0);
const pendingKey = (kind: Kind, key: string) => `${kind}\u0000${key}`;

type MineMaps = { [K in Kind]: Map<string, Mine[K]> };

/**
 * The browser's copy of the library and of the user's own data, and the sync that keeps it (#27):
 * everything is held in memory for the UI and mirrored to IndexedDB, so the app opens and works
 * with the server down. Edits go to IndexedDB and an outbox first, then to POST /me/sync; changes
 * come from GET /library and GET /me/sync with their cursors. Rows merge the server's way: the
 * newest updatedAt wins, and deleted loops and history stay deleted.
 */
export class Sync {
  catalogChannels = new Map<string, Channel>();
  videos = new Map<string, Video>();
  mine = Object.fromEntries(KINDS.map((k) => [k, new Map()])) as MineMaps;
  elements: Elements | null = null;
  /** When the last full sync succeeded (ms), or null if never. */
  lastSyncAt: number | null = null;
  /** The catalog copy expired without a sync; it comes back with the next one. */
  expired = false;
  /** Edits not yet accepted by the server, by kind and key, with their updatedAt. */
  private pending = new Map<string, string>();
  /** Rows the server refused, for the UI to mention. */
  rejected: Rejected[] = [];
  syncing = false;

  private listeners = new Set<() => void>();
  private flushTimer: ReturnType<typeof setTimeout> | null = null;
  private flushing: Promise<void> | null = null;

  private constructor(private db: DB, private api: Api, private now: () => number) {}

  get pendingCount() { return this.pending.size; }

  /** Loads the browser's copy, dropping the catalog if it has expired. */
  static async load(db: DB, api: Api, now: () => number = Date.now): Promise<Sync> {
    const s = new Sync(db, api, now);
    for (const c of await db.getAll('catalogChannels')) s.catalogChannels.set(c.id, c);
    for (const v of await db.getAll('videos')) s.videos.set(v.id, v);
    for (const kind of KINDS) {
      const map = s.mine[kind] as Map<string, Mine[Kind]>;
      for (const row of await db.getAll(STORE[kind])) map.set(keyOf(kind, row as never), row);
    }
    for (const e of await db.getAll('outbox')) s.pending.set(pendingKey(e.kind, keyOf(e.kind, e.row as never)), e.row.updatedAt);
    s.elements = ((await db.get('meta', 'elements')) as Elements | undefined) ?? null;
    s.lastSyncAt = ((await db.get('meta', 'lastSyncAt')) as number | undefined) ?? null;
    await s.expire();
    return s;
  }

  onChange(l: () => void): () => void {
    this.listeners.add(l);
    return () => this.listeners.delete(l);
  }

  private changed() { this.listeners.forEach((l) => l()); }

  async getMeta<T>(key: string): Promise<T | undefined> { return (await this.db.get('meta', key)) as T | undefined; }
  async setMeta(key: string, value: unknown) { await this.db.put('meta', value, key); }

  /** The signed-in user, kept only with "Keep me signed in", to open offline (#27). */
  profile(): Promise<User | undefined> { return this.getMeta<User>('profile'); }
  async setProfile(user: User | null) {
    if (user) await this.setMeta('profile', user);
    else await this.db.delete('meta', 'profile');
  }

  // ---- Edits -------------------------------------------------------------------------------

  /** Stores a local edit and queues it for the server. Deleted rows leave the local copy. */
  async edit<K extends Kind>(kind: K, row: Mine[K]) {
    const key = keyOf(kind, row);
    const map = this.mine[kind] as Map<string, Mine[K]>;
    const deleted = 'deleted' in row && row.deleted === true;
    if (deleted) map.delete(key);
    else map.set(key, row);
    this.pending.set(pendingKey(kind, key), row.updatedAt);
    const tx = this.db.transaction([STORE[kind], 'outbox'], 'readwrite');
    const store = tx.objectStore(STORE[kind]);
    await Promise.all([deleted ? store.delete(key) : store.put(row as never), tx.objectStore('outbox').add({ kind, row } as OutboxEntry), tx.done]);
    if (kind === 'channels' && deleted) await this.dropChannel(key);
    this.changed();
    this.scheduleFlush();
  }

  /** Sends the outbox soon, unless offline (then the next sync sends it). */
  private scheduleFlush() {
    if (this.flushTimer) clearTimeout(this.flushTimer);
    this.flushTimer = setTimeout(() => {
      this.flushTimer = null;
      if (!this.api.offline) this.flush().catch(() => {});
    }, FLUSH_DELAY_MS);
  }

  /** Sends queued edits with POST /me/sync. Throws OfflineError while the server is down. */
  flush(): Promise<void> {
    this.flushing ??= this.flushOnce().finally(() => { this.flushing = null; });
    return this.flushing;
  }

  private async flushOnce() {
    for (;;) {
      const entries = await this.db.getAll('outbox', undefined, MAX_PUSH);
      if (entries.length === 0) return;
      // The latest edit of each row is the one that counts.
      const latest = new Map<string, OutboxEntry>();
      for (const e of entries) latest.set(pendingKey(e.kind, keyOf(e.kind, e.row as never)), e);
      const changes: SyncChanges = {};
      for (const e of latest.values()) ((changes[e.kind] ??= []) as Mine[Kind][]).push(e.row);
      const result = await this.api.post<SyncResult>('/me/sync', changes);
      const tx = this.db.transaction('outbox', 'readwrite');
      await Promise.all([...entries.map((e) => tx.store.delete(e.seq!)), tx.done]);
      for (const [k, e] of latest) {
        // A newer edit of the same row may have been queued while this was in flight.
        if (this.pending.get(k) === e.row.updatedAt) this.pending.delete(k);
      }
      if (result.rejected.length) this.rejected = [...this.rejected, ...result.rejected].slice(-50);
      this.changed();
      if (entries.length < MAX_PUSH) return;
    }
  }

  // ---- Pulling -----------------------------------------------------------------------------

  /**
   * Sends the outbox, then fetches what changed: the user's own rows, then the catalog for
   * their channels. Throws OfflineError if the server can't be reached; the copy stays as it is.
   */
  async syncNow() {
    if (this.syncing) return;
    this.syncing = true;
    this.changed();
    try {
      await this.flush();
      const followed = this.followedIds();
      await this.pullMine();
      const catalogCursor = ((await this.getMeta<string>('libraryCursor')) ?? '0');
      await this.pullLibrary();
      // Channels followed on another device since: their rows can be older than our cursor.
      if (catalogCursor !== '0') {
        for (const id of this.followedIds()) if (!followed.has(id)) await this.fetchChannel(id);
      }
      if (!this.elements) await this.fetchElements();
      await this.trimHistory();
      this.lastSyncAt = this.now();
      this.expired = false;
      await this.setMeta('lastSyncAt', this.lastSyncAt);
      if (this.pending.size) await this.flush();
    } finally {
      this.syncing = false;
      this.changed();
    }
  }

  followedIds(): Set<string> {
    return new Set(this.mine.channels.keys());
  }

  private async pullMine() {
    let cursor = (await this.getMeta<string>('syncCursor')) ?? '0';
    for (;;) {
      const page = await this.api.get<SyncPage>(`/me/sync?since=${cursor}`);
      await this.applyMine(page.changes);
      cursor = page.cursor;
      await this.setMeta('syncCursor', cursor);
      this.changed();
      if (!page.more) return;
    }
  }

  private async pullLibrary() {
    let cursor = (await this.getMeta<string>('libraryCursor')) ?? '0';
    for (;;) {
      const page = await this.api.get<LibraryPage>(`/library?since=${cursor}`);
      await this.applyLibrary(page);
      cursor = page.cursor;
      await this.setMeta('libraryCursor', cursor);
      this.changed();
      if (!page.more) return;
    }
  }

  /** All of one channel's catalog rows, after adding it (they may be older than the cursor). */
  async fetchChannel(id: string) {
    let cursor = '0';
    for (;;) {
      const page = await this.api.get<LibraryPage>(`/library?channel=${encodeURIComponent(id)}&since=${cursor}`);
      await this.applyLibrary(page);
      cursor = page.cursor;
      this.changed();
      if (!page.more) return;
    }
  }

  async fetchElements() {
    this.elements = await this.api.get<Elements>('/elements');
    await this.setMeta('elements', this.elements);
  }

  /** Applies catalog changes; a deleted channel takes its videos with it. */
  async applyLibrary(page: LibraryPage) {
    const tx = this.db.transaction(['catalogChannels', 'videos'], 'readwrite');
    const channels = tx.objectStore('catalogChannels');
    const videos = tx.objectStore('videos');
    const ops: Promise<unknown>[] = [];
    for (const c of page.channels) { this.catalogChannels.set(c.id, c); ops.push(channels.put(c)); }
    for (const v of page.videos) { this.videos.set(v.id, v); ops.push(videos.put(v)); }
    for (const id of page.deleted.videos ?? []) { this.videos.delete(id); ops.push(videos.delete(id)); }
    await Promise.all([...ops, tx.done]);
    for (const id of page.deleted.channels ?? []) await this.dropChannel(id);
  }

  /** Forgets a channel's catalog rows (deleted from the catalog, or no longer followed). */
  private async dropChannel(id: string) {
    this.catalogChannels.delete(id);
    const ids = [...this.videos.values()].filter((v) => v.channelId === id).map((v) => v.id);
    for (const v of ids) this.videos.delete(v);
    const tx = this.db.transaction(['catalogChannels', 'videos'], 'readwrite');
    await Promise.all([tx.objectStore('catalogChannels').delete(id), ...ids.map((v) => tx.objectStore('videos').delete(v)), tx.done]);
  }

  /** Applies the user's rows from the server, keeping local edits that are newer and unsent. */
  async applyMine(changes: SyncChanges) {
    const dropped: string[] = [];
    for (const kind of KINDS) {
      const rows = (changes[kind] ?? []) as Mine[Kind][];
      if (rows.length === 0) continue;
      const map = this.mine[kind] as Map<string, Mine[Kind]>;
      const tx = this.db.transaction(STORE[kind], 'readwrite');
      const ops: Promise<unknown>[] = [];
      for (const row of rows) {
        const key = keyOf(kind, row as never);
        const mine = this.pending.get(pendingKey(kind, key));
        const deleted = 'deleted' in row && row.deleted === true;
        const sticky = deleted && STICKY_DELETE.includes(kind);
        // An unsent edit that's newer than the server's row wins, except against a sticky delete.
        if (mine != null && time(mine) > time(row.updatedAt) && !sticky) continue;
        if (deleted) {
          map.delete(key);
          ops.push(tx.store.delete(key));
          if (kind === 'channels') dropped.push(key);
        } else {
          map.set(key, row);
          ops.push(tx.store.put(row as never));
        }
      }
      await Promise.all([...ops, tx.done]);
    }
    for (const id of dropped) await this.dropChannel(id);
  }

  /** Keeps the newest HISTORY_KEEP plays in the browser, and any not sent yet. */
  async trimHistory() {
    const plays = [...this.mine.history.values()];
    if (plays.length <= HISTORY_KEEP) return;
    plays.sort((a, b) => time(b.startedAt) - time(a.startedAt));
    const old = plays.slice(HISTORY_KEEP).filter((p) => !this.pending.has(pendingKey('history', p.id)));
    if (old.length === 0) return;
    const tx = this.db.transaction(STORE.history, 'readwrite');
    for (const p of old) this.mine.history.delete(p.id);
    await Promise.all([...old.map((p) => tx.store.delete(p.id)), tx.done]);
  }

  // ---- Expiry and sign-out -----------------------------------------------------------------

  /** Drops the catalog copy after EXPIRY_MS without a sync; the user's own rows stay (#46). */
  async expire() {
    if (this.lastSyncAt == null || this.now() - this.lastSyncAt <= EXPIRY_MS) return;
    this.catalogChannels.clear();
    this.videos.clear();
    this.elements = null;
    const tx = this.db.transaction(['catalogChannels', 'videos', 'meta'], 'readwrite');
    await Promise.all([
      tx.objectStore('catalogChannels').clear(),
      tx.objectStore('videos').clear(),
      tx.objectStore('meta').delete('libraryCursor'),
      tx.objectStore('meta').delete('elements'),
      tx.done,
    ]);
    this.expired = true;
    this.changed();
  }

  /** Stops timers; the caller deletes the database (signing out). */
  close() {
    if (this.flushTimer) clearTimeout(this.flushTimer);
    this.listeners.clear();
    this.db.close();
  }
}

export const isOffline = (e: unknown) => e instanceof OfflineError;
export const isSignedOut = (e: unknown) => e instanceof ApiError && e.status === 401;
export { KEY };
