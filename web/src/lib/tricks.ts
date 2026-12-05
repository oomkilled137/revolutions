/**
 * The web's port of core's trick grouping (TrickGrouping, and TrickNamer's normalize and
 * styleOf). The server names each video's trick with core; the web only needs these to group,
 * to apply the user's aliases, and to key a trick the user typed in. tricks.test.ts checks them
 * against core/src/test/resources/trick-fixtures.json, which core's own tests check too.
 */

export interface Trick {
  style: string;
  name: string;
}

export const DEFAULT_STYLE = '1A';
const NUMBER_WORDS = ['zero', 'one', 'two', 'three', 'four', 'five', 'six', 'seven', 'eight', 'nine', 'ten'];
const ARTICLES = new Set(['the', 'a', 'an']);

/** Matching form of a name: case, punctuation, articles, plurals and number words don't count. */
export function normalize(name: string): string {
  return name
    .toLowerCase()
    .replaceAll('&', ' and ')
    .replace(/['´’`]s\b/g, 's')
    .replace(/[^a-z0-9 ]/g, ' ')
    .split(' ')
    .filter((w) => w.length > 0 && !ARTICLES.has(w))
    .map((w) => (/^-?\d+$/.test(w) ? (NUMBER_WORDS[Number(w)] ?? w) : w))
    .map((w) => (w.length > 3 && w.endsWith('s') && !w.endsWith('ss') && !w.endsWith('is') && !w.endsWith('us') ? w.slice(0, -1) : w))
    .join(' ');
}

const STYLE = /\b([1-5])a\b|\b(offstring)\b|\b(counterweight)\b/i;

export function styleOf(title: string): string {
  const m = STYLE.exec(title);
  if (!m) return DEFAULT_STYLE;
  if (m[1]) return m[1] + 'A';
  if (m[2]) return '4A';
  return '5A';
}

export const keyOf = (t: Trick) => `${t.style}|${normalize(t.name)}`;

const hasUpper = (s: string) => s !== s.toLowerCase();

/** The most common spelling, preferring one with capitals ("Eli Hops" over "eli hops"). */
export function displayName(names: string[]): string {
  const counts = new Map<string, number>();
  for (const n of names) counts.set(n, (counts.get(n) ?? 0) + 1);
  const best = [...counts.entries()].sort((a, b) => Number(hasUpper(b[0])) - Number(hasUpper(a[0])) || b[1] - a[1])[0][0];
  return hasUpper(best) ? best : best.split(' ').map((w) => w.charAt(0).toUpperCase() + w.slice(1)).join(' ');
}

/**
 * The trick a video teaches: the user's own if set ("" = none), else the server's name from its
 * title, renamed by any alias the user made for that trick's key.
 */
export function trickOf(title: string, named: Trick | null | undefined, userTrick: string | null | undefined, aliases: Map<string, string>): Trick | null {
  if (userTrick === '') return null;
  if (userTrick != null) return { style: styleOf(title), name: userTrick };
  if (!named) return null;
  const alias = aliases.get(keyOf(named));
  return alias ? { ...named, name: alias } : named;
}

export interface Group<T> {
  key: string;
  name: string;
  style: string;
  items: T[];
}

/** Groups [items] by trick, sorted by name; videos with no trick are `unmatched`. */
export function group<T>(items: T[], trick: (item: T) => Trick | null): { groups: Group<T>[]; unmatched: T[] } {
  const unmatched: T[] = [];
  const byKey = new Map<string, { tricks: Trick[]; items: T[] }>();
  for (const item of items) {
    const t = trick(item);
    if (!t) {
      unmatched.push(item);
      continue;
    }
    const key = keyOf(t);
    const g = byKey.get(key) ?? { tricks: [], items: [] };
    g.tricks.push(t);
    g.items.push(item);
    byKey.set(key, g);
  }
  const groups = [...byKey.entries()].map(([key, g]) => ({
    key,
    name: displayName(g.tricks.map((t) => t.name)),
    style: g.tricks[0].style,
    items: g.items,
  }));
  groups.sort((a, b) => a.name.localeCompare(b.name, undefined, { sensitivity: 'base' }));
  return { groups, unmatched };
}
