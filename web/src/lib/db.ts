import { deleteDB, openDB, type DBSchema, type IDBPDatabase } from 'idb';
import type { Channel, SyncAlias, SyncChannel, SyncHiddenElement, SyncLoop, SyncPlay, SyncSetting, SyncVideoState, Video } from './api';

/** The user's own kinds of rows, named as in the sync API (SyncChanges). */
export interface Mine {
  channels: SyncChannel;
  videoStates: SyncVideoState;
  loops: SyncLoop;
  history: SyncPlay;
  aliases: SyncAlias;
  hiddenElements: SyncHiddenElement;
  settings: SyncSetting;
}
export type Kind = keyof Mine;
export const KINDS: Kind[] = ['channels', 'videoStates', 'loops', 'history', 'aliases', 'hiddenElements', 'settings'];

/** Each kind's key field. */
export const KEY: { [K in Kind]: keyof Mine[K] & string } = {
  channels: 'channelId',
  videoStates: 'videoId',
  loops: 'id',
  history: 'id',
  aliases: 'key',
  hiddenElements: 'element',
  settings: 'key',
};
export const keyOf = <K extends Kind>(kind: K, row: Mine[K]) => String(row[KEY[kind]]);

/** An edit waiting to be sent with POST /me/sync. */
export interface OutboxEntry<K extends Kind = Kind> {
  seq?: number;
  kind: K;
  row: Mine[K];
}

interface Schema extends DBSchema {
  meta: { key: string; value: unknown };
  catalogChannels: { key: string; value: Channel };
  videos: { key: string; value: Video; indexes: { channelId: string } };
  myChannels: { key: string; value: SyncChannel };
  videoStates: { key: string; value: SyncVideoState };
  loops: { key: string; value: SyncLoop };
  history: { key: string; value: SyncPlay };
  aliases: { key: string; value: SyncAlias };
  hiddenElements: { key: string; value: SyncHiddenElement };
  settings: { key: string; value: SyncSetting };
  outbox: { key: number; value: OutboxEntry };
}

/** The IndexedDB store holding each kind (the catalog has its own `catalogChannels`). */
export const STORE = {
  channels: 'myChannels',
  videoStates: 'videoStates',
  loops: 'loops',
  history: 'history',
  aliases: 'aliases',
  hiddenElements: 'hiddenElements',
  settings: 'settings',
} as const satisfies { [K in Kind]: keyof Schema };

export type DB = IDBPDatabase<Schema>;
export const DB_NAME = 'revolutions';

/**
 * The browser's copy (#27): the catalog rows of the user's channels, their own rows, and the
 * outbox. Short-term only: the catalog expires after a week without a sync (see Sync), and
 * signing out deletes the whole database.
 */
export function open(name = DB_NAME): Promise<DB> {
  return openDB<Schema>(name, 1, {
    upgrade(db) {
      db.createObjectStore('meta');
      db.createObjectStore('catalogChannels', { keyPath: 'id' });
      db.createObjectStore('videos', { keyPath: 'id' }).createIndex('channelId', 'channelId');
      for (const kind of KINDS) db.createObjectStore(STORE[kind], { keyPath: KEY[kind] });
      db.createObjectStore('outbox', { keyPath: 'seq', autoIncrement: true });
    },
  });
}

export function destroy(name = DB_NAME): Promise<void> {
  return deleteDB(name);
}
