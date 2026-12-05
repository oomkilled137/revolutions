<script lang="ts">
  import Icon from '../components/Icon.svelte';
  import TopBar from '../components/TopBar.svelte';
  import { app } from '../lib/app.svelte';
  import { plural } from '../lib/format';
  import { elementUrl, link, trickUrl } from '../lib/router.svelte';
  import { group } from '../lib/tricks';

  let { key }: { key: string } = $props();
  const element = $derived(app.element(key));
  const items = $derived(app.itemsWithElement(key));
  const tricks = $derived(group(items, (i) => i.trick));
  const members = $derived(app.elements.filter((e) => e.type === key));
  const hidden = $derived(app.hidden.has(key));
</script>

<TopBar title={element?.name ?? 'Element'} subtitle={`${plural(tricks.groups.length, 'trick')} · ${plural(items.length, 'video')}`} back fallback="/?view=elements" />

{#if hidden}
  <div class="list-item">
    <div class="text body-medium variant">Hidden from your lists.</div>
    <button class="btn text" onclick={() => app.setHidden(new Set([...(app.sync?.mine.hiddenElements.keys() ?? [])].filter((k) => k !== key && !app.ancestors(key).includes(k))))}>Show</button>
  </div>
{/if}

{#if members.length}
  <div class="section-header">Kinds of {element?.name.toLowerCase()}</div>
  <div class="chips">
    {#each members as m (m.key)}<a class="chip" href={elementUrl(m.key)} onclick={link}>{m.name}</a>{/each}
  </div>
{/if}

<div class="section-header">Tricks</div>
{#each tricks.groups as g (g.key)}
  <a class="list-item clickable" href={trickUrl(g.key)} onclick={link}>
    <div class="text">
      <div class="body-large ellipsis">{g.name}</div>
      <div class="body-medium variant">{g.style} · {plural(g.items.length, 'video')}</div>
    </div>
    <Icon name="chevronRight" />
  </a>
{/each}
{#if tricks.unmatched.length}
  <div class="list-item"><div class="text body-medium variant">And {plural(tricks.unmatched.length, 'video')} not about one trick.</div></div>
{/if}

<style>
  .chips a { text-decoration: none; }
</style>
