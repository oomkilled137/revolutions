<script lang="ts">
  import { app, type Item } from '../lib/app.svelte';
  import { date } from '../lib/format';
  import { link, watchUrl } from '../lib/router.svelte';
  import Icon from './Icon.svelte';
  import Menu from './Menu.svelte';
  import Thumb from './Thumb.svelte';
  import TrickDialog from './TrickDialog.svelte';

  let { item, showTrick = true, detail }: { item: Item; showTrick?: boolean; detail?: string } = $props();
  let changing = $state(false);
  const v = $derived(item.video);
  const fav = $derived(item.state?.favorite ?? false);
  const tutorial = $derived(app.isTutorial(item));
</script>

<div class="row">
  <a class="list-item clickable" href={watchUrl(v.id)} onclick={link}>
    <Thumb url={v.thumbnailUrl} duration={v.durationSec} width={136} />
    <div class="text">
      <div class="body-large clamp2">{v.title}</div>
      <div class="body-small variant ellipsis">
        {#if detail}{detail}{:else}{item.channelTitle}{v.publishedAt ? ' · ' + date(v.publishedAt) : ''}{/if}
      </div>
      {#if showTrick && item.trick}<div class="label-medium trick ellipsis">{item.trick.name} · {item.trick.style}</div>{/if}
    </div>
  </a>
  <button class="icon-btn" class:selected={fav} onclick={() => app.toggleFavorite(v.id)} aria-label={fav ? 'Remove from favorites' : 'Add to favorites'} aria-pressed={fav}>
    <Icon name={fav ? 'favorite' : 'favoriteBorder'} />
  </button>
  <Menu>
    <button class="menu-item" onclick={() => (changing = true)}><Icon name="edit" size={20} /> Change trick…</button>
    <button class="menu-item" onclick={() => app.setUserKind(v.id, tutorial ? 'other' : 'tutorial')}>
      <Icon name={tutorial ? 'visibilityOff' : 'school'} size={20} /> {tutorial ? 'Not a tutorial' : 'Is a tutorial'}
    </button>
    {#if item.state?.userKind}
      <button class="menu-item" onclick={() => app.setUserKind(v.id, null)}><Icon name="sync" size={20} /> Kind: automatic</button>
    {/if}
    <a class="menu-item" href="https://www.youtube.com/watch?v={v.id}" target="_blank" rel="noopener"><Icon name="openInNew" size={20} /> Open in YouTube</a>
  </Menu>
</div>

<TrickDialog bind:open={changing} {item} />

<style>
  .row { display: flex; align-items: center; padding-right: 4px; }
  .row .list-item { flex: 1; min-width: 0; padding-right: 4px; align-items: flex-start; }
  .trick { color: var(--primary); margin-top: 2px; }
</style>
