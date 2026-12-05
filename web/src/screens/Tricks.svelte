<script lang="ts">
  import HideElements from '../components/HideElements.svelte';
  import Icon from '../components/Icon.svelte';
  import LoopStrip from '../components/LoopStrip.svelte';
  import TopBar from '../components/TopBar.svelte';
  import VideoRow from '../components/VideoRow.svelte';
  import { app } from '../lib/app.svelte';
  import { plural } from '../lib/format';
  import { media } from '../lib/media.svelte';
  import { more, PAGE } from '../lib/more';
  import { elementUrl, link, router, trickUrl } from '../lib/router.svelte';
  import { normalize } from '../lib/tricks';

  type View = 'videos' | 'tricks' | 'elements';
  const VIEWS: { id: View; label: string }[] = [{ id: 'videos', label: 'Videos' }, { id: 'tricks', label: 'Tricks' }, { id: 'elements', label: 'Elements' }];
  const view = $derived((router.query.get('view') as View | null) ?? 'videos');
  let query = $state('');
  let limit = $state(PAGE);
  $effect(() => { void view; void query; limit = PAGE; });

  const q = $derived(normalize(query));
  const matches = (s: string) => !q || normalize(s).includes(q);
  const videos = $derived(app.tutorials.filter((i) => matches(i.video.title) || (i.trick != null && matches(i.trick.name))));
  const tricks = $derived(app.tricks.groups.filter((g) => matches(g.name)));
  const sections = $derived(
    (['Mount', 'Combo', 'Element'] as const)
      .map((kind) => ({ kind, items: app.elementSummary.filter((s) => s.element.kind === kind && !app.hidden.has(s.element.key) && matches(s.element.name)) }))
      .filter((s) => s.items.length),
  );
  const setView = (v: View) => router.go(v === 'videos' ? '/' : `/?view=${v}`, true);
</script>

<TopBar title="Tricks" subtitle={app.syncing ? 'Syncing…' : `${plural(app.tutorials.length, 'tutorial')} · ${plural(app.tricks.groups.length, 'trick')}`}>
  {#snippet actions()}
    {#if media.compact}<a class="icon-btn" href="/settings" onclick={link} aria-label="Settings"><Icon name="settings" /></a>{/if}
  {/snippet}
</TopBar>

<div class="controls">
  <label class="search">
    <Icon name="search" />
    <input type="search" placeholder={view === 'elements' ? 'Search elements' : view === 'tricks' ? 'Search tricks' : 'Search videos'} bind:value={query} aria-label="Search" />
    {#if query}<button class="icon-btn" onclick={() => (query = '')} aria-label="Clear"><Icon name="close" /></button>{/if}
  </label>
  <div class="chips">
    {#each VIEWS as v (v.id)}
      <button class="chip" class:selected={view === v.id} onclick={() => setView(v.id)} aria-pressed={view === v.id}>
        {#if view === v.id}<Icon name="check" size={18} />{/if}{v.label}
      </button>
    {/each}
    <HideElements />
  </div>
</div>

{#if app.channels.length === 0}
  <div class="empty">
    <div class="icon-wrap"><Icon name="subscriptions" size={64} /></div>
    <p class="body-large">Choose channels to fill your library.</p>
    <a class="btn" href="/channels/add" onclick={link}>Choose channels</a>
  </div>
{:else if view === 'videos'}
  {#if !query}<LoopStrip />{/if}
  {#if videos.length === 0}
    <div class="empty"><p class="body-large">{app.syncing ? 'Loading your library…' : query ? 'No videos match.' : 'No tutorials yet.'}</p></div>
  {/if}
  {#each videos.slice(0, limit) as item (item.video.id)}
    <VideoRow {item} />
  {/each}
  {#if limit < videos.length}<div use:more={() => (limit += PAGE)} class="sentinel"></div>{/if}
{:else if view === 'tricks'}
  {#each tricks.slice(0, limit) as g (g.key)}
    <a class="list-item clickable" href={trickUrl(g.key)} onclick={link}>
      <div class="text">
        <div class="body-large ellipsis">{g.name}</div>
        <div class="body-medium variant">{g.style} · {plural(g.items.length, 'video')}</div>
      </div>
      <Icon name="chevronRight" />
    </a>
  {/each}
  {#if limit < tricks.length}<div use:more={() => (limit += PAGE)} class="sentinel"></div>{/if}
  {#if tricks.length === 0}<div class="empty"><p class="body-large">No tricks match.</p></div>{/if}
{:else}
  {#each sections as s (s.kind)}
    <div class="section-header">{s.kind === 'Element' ? 'Elements' : s.kind + 's'}</div>
    {#each s.items as e (e.element.key)}
      <a class="list-item clickable" href={elementUrl(e.element.key)} onclick={link}>
        <div class="text">
          <div class="body-large ellipsis">{e.element.name}</div>
          <div class="body-medium variant">{plural(e.tricks, 'trick')} · {plural(e.videos, 'video')}</div>
        </div>
        <Icon name="chevronRight" />
      </a>
    {/each}
  {/each}
  {#if sections.length === 0}<div class="empty"><p class="body-large">{app.elements.length ? 'No elements match.' : 'Elements load with the next sync.'}</p></div>{/if}
{/if}

<style>
  .controls { position: sticky; top: 64px; z-index: 4; display: flex; flex-direction: column; gap: 8px; padding: 0 0 8px; background: var(--surface); }
  .search { margin: 0 16px; }
  .sentinel { height: 1px; }
</style>
