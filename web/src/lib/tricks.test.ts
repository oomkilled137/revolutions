import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { displayName, group, normalize, styleOf, trickOf } from './tricks';

/** The same cases core's TrickFixturesTest checks, so the port can't drift from core. */
const fixtures = JSON.parse(readFileSync(resolve(process.cwd(), '../core/src/test/resources/trick-fixtures.json'), 'utf8'));

describe('matches core', () => {
  it.each(fixtures.normalize as [string, string][])('normalize(%s)', (input, want) => expect(normalize(input)).toBe(want));
  it.each(fixtures.styleOf as [string, string][])('styleOf(%s)', (input, want) => expect(styleOf(input)).toBe(want));
  it.each(fixtures.displayName as [string[], string][])('displayName(%j)', (input, want) => expect(displayName(input)).toBe(want));
});

describe('grouping', () => {
  const v = (title: string, name: string | null, userTrick: string | null = null) => ({ title, named: name ? { style: '1A', name } : null, userTrick });
  const aliases = new Map([['1A|trapeze', 'Trapeze (mount)']]);
  const of = (x: ReturnType<typeof v>) => trickOf(x.title, x.named, x.userTrick, aliases);

  it('groups spellings of one trick and sorts by name', () => {
    const r = group([v('Eli Hops tutorial', 'eli hops'), v('Kwyjibo', 'Kwyjibo'), v('ELI HOP!', 'Eli Hop'), v('vlog', null)], of);
    expect(r.groups.map((g) => [g.name, g.items.length])).toEqual([['Eli Hop', 2], ['Kwyjibo', 1]]);
    expect(r.unmatched.length).toBe(1);
  });

  it("applies the user's aliases and own tricks", () => {
    const r = group([v('Trapeze', 'Trapeze'), v('Some combo', 'Combo', 'Trapeze (mount)'), v('Not one', 'Thing', '')], of);
    expect(r.groups.map((g) => [g.name, g.items.length])).toEqual([['Trapeze (mount)', 2]]);
    expect(r.unmatched.length).toBe(1);
  });
});
