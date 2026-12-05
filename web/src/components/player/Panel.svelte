<script lang="ts">
  import Icon from '../Icon.svelte';
  import Thumb from '../Thumb.svelte';
  import { app, type Item } from '../../lib/app.svelte';
  import { clock, date, fmt, plural } from '../../lib/format';
  import type { LoopController } from '../../lib/loop.svelte';
  import { elementUrl, link, trickUrl, watchUrl } from '../../lib/router.svelte';
  import { speedOf } from '../../lib/speed';
  import { keyOf } from '../../lib/tricks';

  /** What's under the video: saved loops and chapters, element mentions, and the trick's other videos. */
  let { item, videoId, ctrl, onEdit }: { item: Item | undefined; videoId: string; ctrl: LoopController; onEdit: (loopId: string) => void } = $props();

  type Tab = 'loops' | 'elements' | 'more';
  let tab = $state<Tab>('loops');
  const loops = $derived(app.loopsFor(videoId));
  const chapters = $derived(item?.video.chapters ?? []);
  const mentions = $derived(item?.video.elements ?? []);
  const trick = $derived(item?.trick ? app.trickByKey.get(keyOf(item.trick)) : undefined);
  const others = $derived(trick?.items.filter((i) => i.video.id !== videoId) ?? []);
  const timed = $derived(mentions.filter((m) => m.sec != null).sort((a, b) => a.sec! - b.sec!));
  const untimed = $derived([...new Set(mentions.filter((m) => m.sec == null).map((m) => m.element))]);
  const active = (start: number, end: number | null | undefined) => ctrl.a === start && (ctrl.b === end || end == null) && ctrl.step !== 'off';
</script>

<div class="panel">
  {#if item}
    <div class="about">
      <h2 class="title-large">{item.video.title}</h2>
      <div class="body-medium variant">
        {item.channelTitle}{item.video.publishedAt ? ' · ' + date(item.video.publishedAt) : ''}{item.video.durationSec ? ' · ' + clock(item.video.durationSec) : ''}
      </div>
      <div class="chips actions">
        <button class="chip" class:selected={item.state?.favorite} onclick={() => app.toggleFavorite(videoId)} aria-pressed={item.state?.favorite ?? false}>
          <Icon name={item.state?.favorite ? 'favorite' : 'favoriteBorder'} size={18} /> Favorite
        </button>
        {#if item.trick}<a class="chip" href={trickUrl(keyOf(item.trick))} onclick={link}>{item.trick.name} · {item.trick.style}</a>{/if}
        <a class="chip" href="https://www.youtube.com/watch?v={videoId}" target="_blank" rel="noopener"><Icon name="openInNew" size={18} /> Open in YouTube</a>
      </div>
    </div>
  {/if}

  <div class="tabs" role="tablist">
    <button role="tab" class="tab" aria-selected={tab === 'loops'} onclick={() => (tab = 'loops')}>Loops and sections</button>
    <button role="tab" class="tab" aria-selected={tab === 'elements'} onclick={() => (tab = 'elements')}>Elements</button>
    {#if others.length}<button role="tab" class="tab" aria-selected={tab === 'more'} onclick={() => (tab = 'more')}>More {trick?.name}</button>{/if}
  </div>

  {#if tab === 'loops'}
    {#if loops.length}
      <div class="section-header">Saved loops</div>
      {#each loops as l (l.id)}
        <div class="list-item clickable" class:active={active(l.startSec, l.endSec)} role="button" tabindex="0"
          onclick={() => ctrl.playSaved({ startSec: l.startSec, endSec: l.endSec, loopId: l.id }, speedOf(l.lastRate) ?? ctrl.defaultSpeed ?? ctrl.speed)}
          onkeydown={(e) => e.key === 'Enter' && ctrl.playSaved({ startSec: l.startSec, endSec: l.endSec, loopId: l.id }, speedOf(l.lastRate) ?? ctrl.speed)}>
          <Icon name="bookmarkAdd" />
          <div class="text">
            <div class="body-large ellipsis">{l.label || 'Loop'}</div>
            <div class="body-medium variant">{fmt(l.startSec)} – {l.endSec != null ? fmt(l.endSec) : 'end'}{l.lastRate ? ' · ' + (speedOf(l.lastRate)?.label ?? '') : ''}</div>
          </div>
          <button class="icon-btn" onclick={(e) => { e.stopPropagation(); onEdit(l.id); }} aria-label="Rename"><Icon name="edit" size={20} /></button>
          <button class="icon-btn" onclick={(e) => { e.stopPropagation(); app.deleteLoop(l.id); app.toast('Loop deleted'); }} aria-label="Delete"><Icon name="delete" size={20} /></button>
        </div>
      {/each}
    {/if}
    {#if chapters.length}
      <div class="section-header">Chapters</div>
      {#each chapters as c, i (i)}
        <button class="list-item clickable" class:active={active(c.start, c.end)} onclick={() => ctrl.loopSection({ startSec: c.start, endSec: c.end })}>
          <span class="label-large start">{clock(c.start)}</span>
          <div class="text body-large ellipsis">{c.label}</div>
        </button>
      {/each}
    {/if}
    {#if !loops.length && !chapters.length}
      <p class="hint body-medium variant">No sections. Use Revolution to loop a part, then save it to find it here and on your phone.</p>
    {/if}
  {:else if tab === 'elements'}
    {#if timed.length}
      <div class="section-header">In the video</div>
      <div class="chips wrap">
        {#each timed as m, i (i)}
          <button class="chip" onclick={() => ctrl.seek(m.sec!)}>{app.element(m.element)?.name ?? m.element} <span class="variant">{clock(m.sec!)}</span></button>
        {/each}
      </div>
    {/if}
    {#if untimed.length}
      <div class="section-header">Mentioned</div>
      <div class="chips wrap">
        {#each untimed as e (e)}<a class="chip" href={elementUrl(e)} onclick={link}>{app.element(e)?.name ?? e}</a>{/each}
      </div>
    {/if}
    {#if !mentions.length}<p class="hint body-medium variant">No known elements in this video's title or description.</p>{/if}
  {:else}
    {#each others as o (o.video.id)}
      <a class="list-item clickable" href={watchUrl(o.video.id)} onclick={link}>
        <Thumb url={o.video.thumbnailUrl} duration={o.video.durationSec} width={120} />
        <div class="text"><div class="body-medium clamp2">{o.video.title}</div><div class="body-small variant">{o.channelTitle}</div></div>
      </a>
    {/each}
    <p class="hint body-small variant">{plural(others.length, 'other video')} of this trick.</p>
  {/if}
</div>

<style>
  .panel { padding-bottom: 24px; }
  .about { padding: 16px 16px 8px; display: flex; flex-direction: column; gap: 4px; }
  h2 { margin: 0; }
  .actions { padding: 8px 0 0; }
  .chips a { text-decoration: none; }
  .chips.wrap { flex-wrap: wrap; padding-bottom: 8px; }
  .tabs { display: flex; border-bottom: 1px solid var(--outline-variant); overflow-x: auto; scrollbar-width: none; position: sticky; top: 0; background: inherit; z-index: 1; }
  .tab {
    position: relative; flex: none; height: 48px; padding: 0 16px; border: none; background: transparent; cursor: pointer;
    color: var(--on-surface-variant); font: 500 14px/20px var(--font); letter-spacing: 0.1px;
  }
  .tab[aria-selected='true'] { color: var(--primary); }
  .tab[aria-selected='true']::after { content: ''; position: absolute; left: 16px; right: 16px; bottom: 0; height: 3px; border-radius: 3px 3px 0 0; background: var(--primary); }
  .start { width: 56px; color: var(--primary); font-variant-numeric: tabular-nums; }
  .active { background: var(--secondary-container); color: var(--on-secondary-container); }
  .hint { padding: 16px; margin: 0; }
  .variant { color: var(--on-surface-variant); }
</style>
