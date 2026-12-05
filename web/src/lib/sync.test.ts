import 'fake-indexeddb/auto';
import { beforeEach, describe, expect, it } from 'vitest';
import { Api, type Channel, type SyncChanges, type SyncLoop, type Video } from './api';
import { destroy, open, KINDS, KEY, type Kind } from './db';
import { EXPIRY_MS, HISTORY_KEEP, Sync } from './sync';

/**
 * A server in memory that merges like the real one (#24, #25): one sequence numbers every
 * change, the newest updatedAt wins, and deleted loops stay deleted. `down` makes it unreachable.
 */
class FakeServer {
  seq = 0;
  down = false;
  rows = new Map<string, { kind: Kind; row: Record<string, unknown>; seq: number }>();
  channels = new Map<string, { channel: Channel; seq: number }>();
  videos = new Map<string, { video: Video; seq: number }>();
  requests: string[] = [];

  addChannel(id: string, videos: string[]) {
    this.channels.set(id, { channel: { id, title: id, builtIn: false, importStatus: 'ready', videoCount: videos.length }, seq: ++this.seq });
    for (const v of videos) this.videos.set(v, { video: { id: v, channelId: id, title: v, wasLive: false, kind: 'tutorial', chapters: [], elements: [] }, seq: ++this.seq });
  }

  follow(id: string, at: string) {
    this.rows.set(`channels:${id}`, { kind: 'channels', row: { channelId: id, deleted: false, updatedAt: at }, seq: ++this.seq });
  }

  private followed() {
    return new Set([...this.rows.values()].filter((r) => r.kind === 'channels' && !r.row.deleted).map((r) => r.row.channelId as string));
  }

  fetch = (async (url: string, init: RequestInit) => {
    this.requests.push(`${init.method} ${url}`);
    if (this.down) throw new TypeError('Failed to fetch');
    const u = new URL(url, 'http://x');
    const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
    if (u.pathname === '/api/me/sync' && init.method === 'POST') {
      const changes = JSON.parse(init.body as string) as SyncChanges;
      let applied = 0;
      for (const kind of KINDS) {
        for (const row of (changes[kind] ?? []) as Record<string, unknown>[]) {
          const k = `${kind}:${row[KEY[kind]]}`;
          const old = this.rows.get(k);
          const sticky = kind === 'loops' || kind === 'history';
          if (old && sticky && old.row.deleted) continue;
          if (old && !(sticky && row.deleted) && Date.parse(row.updatedAt as string) <= Date.parse(old.row.updatedAt as string)) continue;
          this.rows.set(k, { kind, row, seq: ++this.seq });
          applied++;
        }
      }
      return json({ applied, ignored: 0, rejected: [] });
    }
    if (u.pathname === '/api/me/sync') {
      const since = Number(u.searchParams.get('since'));
      const changes: SyncChanges = {};
      for (const r of this.rows.values()) {
        if (r.seq <= since || (since === 0 && r.row.deleted)) continue;
        ((changes[r.kind] ??= []) as unknown[]).push(r.row);
      }
      return json({ cursor: String(this.seq), more: false, changes });
    }
    if (u.pathname === '/api/library') {
      const since = Number(u.searchParams.get('since'));
      const only = u.searchParams.get('channel');
      const followed = this.followed();
      const ok = (ch: string) => followed.has(ch) && (!only || ch === only);
      return json({
        cursor: String(this.seq),
        more: false,
        channels: [...this.channels.values()].filter((c) => c.seq > since && ok(c.channel.id)).map((c) => c.channel),
        videos: [...this.videos.values()].filter((v) => v.seq > since && ok(v.video.channelId)).map((v) => v.video),
        deleted: {},
      });
    }
    if (u.pathname === '/api/elements') return json({ version: 1, elements: [] });
    return new Response('{}', { status: 404 });
  }) as unknown as typeof fetch;
}

let n = 0;
let now = Date.parse('2026-12-01T12:00:00Z');
const clock = () => now;
const iso = (offsetMin = 0) => new Date(now + offsetMin * 60_000).toISOString();

async function device(server: FakeServer) {
  const api = new Api('/api', server.fetch);
  api.accessToken = 'token';
  const name = `test-${++n}`;
  const db = await open(name);
  const sync = await Sync.load(db, api, clock);
  const reopen = async () => { sync.close(); return Sync.load(await open(name), api, clock); };
  return { api, sync, name, reopen };
}

const loop = (id: string, label: string, updatedAt: string, deleted = false): SyncLoop =>
  ({ id, videoId: 'aaaaaaaaaa1', label, startSec: 10, endSec: 14, createdAt: updatedAt, updatedAt, deleted });

beforeEach(() => { now = Date.parse('2026-12-01T12:00:00Z'); });

describe('Sync', () => {
  it('a loop saved on one device plays on the other', async () => {
    const server = new FakeServer();
    const phone = await device(server);
    const laptop = await device(server);
    await phone.sync.edit('loops', loop('L1', 'Kwyjibo', iso()));
    await phone.sync.flush();
    await laptop.sync.syncNow();
    expect([...laptop.sync.mine.loops.values()].map((l) => l.label)).toEqual(['Kwyjibo']);
  });

  it('edits made offline wait in the outbox and survive a reload', async () => {
    const server = new FakeServer();
    const d = await device(server);
    server.down = true;
    await d.sync.edit('loops', loop('L1', 'Offline', iso()));
    await expect(d.sync.syncNow()).rejects.toThrow("Can't reach the server.");
    expect(d.sync.pendingCount).toBe(1);

    const again = await d.reopen();
    expect(again.pendingCount).toBe(1);
    expect(again.mine.loops.get('L1')?.label).toBe('Offline');
    server.down = false;
    await again.syncNow();
    expect(again.pendingCount).toBe(0);
    expect(server.rows.get('loops:L1')?.row.label).toBe('Offline');
  });

  it('an unsent newer edit survives a pull', async () => {
    const server = new FakeServer();
    const a = await device(server);
    const b = await device(server);
    await a.sync.edit('loops', loop('L1', 'Old', iso(-10)));
    await a.sync.flush();
    await b.sync.syncNow();
    server.down = true;
    await b.sync.edit('loops', loop('L1', 'Newer on b', iso(-1)));
    server.down = false;
    // b pulls before its edit is sent (the edit is newer, so it stays)…
    await b.sync.applyMine({ loops: [loop('L1', 'Old', iso(-10))] });
    expect(b.sync.mine.loops.get('L1')?.label).toBe('Newer on b');
    // …and sends it with the next sync.
    await b.sync.syncNow();
    await a.sync.syncNow();
    expect(a.sync.mine.loops.get('L1')?.label).toBe('Newer on b');
  });

  it("deleted loops don't come back", async () => {
    const server = new FakeServer();
    const a = await device(server);
    const b = await device(server);
    await a.sync.edit('loops', loop('L1', 'Kwyjibo', iso(-30)));
    await a.sync.syncNow();
    await b.sync.syncNow();

    await a.sync.edit('loops', loop('L1', 'Kwyjibo', iso(-20), true));
    await a.sync.flush();
    expect(a.sync.mine.loops.size).toBe(0);
    // b renamed it offline after the delete; the delete still wins everywhere.
    server.down = true;
    await b.sync.edit('loops', loop('L1', 'Renamed offline', iso(-10)));
    server.down = false;
    await b.sync.syncNow();
    expect(b.sync.mine.loops.size).toBe(0);
    await a.sync.syncNow();
    expect(a.sync.mine.loops.size).toBe(0);
  });

  it('pulls the catalog of followed channels, including one followed on another device', async () => {
    const server = new FakeServer();
    server.addChannel('UC1', ['v1', 'v2']);
    server.follow('UC1', iso());
    const d = await device(server);
    await d.sync.syncNow();
    expect([...d.sync.videos.keys()].sort()).toEqual(['v1', 'v2']);

    server.addChannel('UC2', ['v3']);
    server.follow('UC2', iso());
    // UC2's rows are older than nothing here, but a real cursor can be past them: fetch whole.
    await d.sync.syncNow();
    expect(server.requests.some((r) => r.includes('/library?channel=UC2&since=0'))).toBe(true);
    expect(d.sync.videos.has('v3')).toBe(true);

    // Unfollowing drops the channel's rows from the browser.
    await d.sync.edit('channels', { channelId: 'UC1', deleted: true, updatedAt: iso(1) });
    expect([...d.sync.videos.keys()]).toEqual(['v3']);
  });

  it('cached YouTube data expires after a week without a sync; loops stay', async () => {
    const server = new FakeServer();
    server.addChannel('UC1', ['v1']);
    server.follow('UC1', iso());
    const d = await device(server);
    await d.sync.edit('loops', loop('L1', 'Mine', iso()));
    await d.sync.syncNow();
    expect(d.sync.videos.size).toBe(1);

    now += EXPIRY_MS - 60_000;
    let again = await d.reopen();
    expect(again.videos.size).toBe(1);

    now += 120_000;
    again = await d.reopen();
    expect(again.videos.size).toBe(0);
    expect(again.expired).toBe(true);
    expect(again.mine.loops.get('L1')?.label).toBe('Mine');

    await again.syncNow();
    expect(again.videos.size).toBe(1);
    expect(again.expired).toBe(false);
  });

  it('keeps only recent history in the browser', async () => {
    const server = new FakeServer();
    const d = await device(server);
    for (let i = 0; i < HISTORY_KEEP + 10; i++) {
      const at = iso(-1000 + i);
      server.rows.set(`history:P${i}`, { kind: 'history', row: { id: `P${i}`, videoId: 'v', startedAt: at, secondsWatched: 5, deleted: false, updatedAt: at }, seq: ++server.seq });
    }
    await d.sync.syncNow();
    expect(d.sync.mine.history.size).toBe(HISTORY_KEEP);
    expect(d.sync.mine.history.has('P0')).toBe(false);
    expect(d.sync.mine.history.has(`P${HISTORY_KEEP + 9}`)).toBe(true);
    expect((await d.reopen()).mine.history.size).toBe(HISTORY_KEEP);
  });

  it('signing out leaves nothing behind', async () => {
    const server = new FakeServer();
    const d = await device(server);
    await d.sync.edit('loops', loop('L1', 'Mine', iso()));
    await d.sync.setProfile({ id: '1', email: 'a@b.c', name: 'A', role: 'user' });
    d.sync.close();
    await destroy(d.name);
    const fresh = await Sync.load(await open(d.name), d.api, clock);
    expect(fresh.mine.loops.size).toBe(0);
    expect(await fresh.profile()).toBeUndefined();
    expect(fresh.pendingCount).toBe(0);
  });
});
