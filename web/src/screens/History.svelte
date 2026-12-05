<script lang="ts">
  import Dialog from '../components/Dialog.svelte';
  import Icon from '../components/Icon.svelte';
  import Menu from '../components/Menu.svelte';
  import Thumb from '../components/Thumb.svelte';
  import TopBar from '../components/TopBar.svelte';
  import { app } from '../lib/app.svelte';
  import { ago, fmt } from '../lib/format';
  import { link, watchUrl } from '../lib/router.svelte';

  let confirmClear = $state(false);
</script>

<TopBar title="History">
  {#snippet actions()}
    {#if app.history.length}<button class="btn text" onclick={() => (confirmClear = true)}>Clear</button>{/if}
  {/snippet}
</TopBar>

{#if !app.keepHistory}
  <div class="list-item"><div class="text body-medium variant">History is off (Settings). Videos still pick up where you left off.</div></div>
{/if}

{#each app.history as h (h.state.videoId)}
  <div class="row">
    <a class="list-item clickable" href={watchUrl(h.state.videoId)} onclick={link}>
      <Thumb url={h.item?.video.thumbnailUrl} duration={h.item?.video.durationSec} width={136} unavailable={!h.item} />
      <div class="text">
        <div class="body-large clamp2">{h.item?.video.title ?? 'Video unavailable'}</div>
        <div class="body-small variant">
          {ago(h.state.lastPlayedAt!)}{h.state.resumeSec ? ` · stopped at ${fmt(h.state.resumeSec)}` : ''}
        </div>
      </div>
    </a>
    <Menu>
      <button class="menu-item" onclick={() => app.clearHistory(h.state.videoId)}><Icon name="delete" size={20} /> Remove from history</button>
    </Menu>
  </div>
{/each}
{#if app.history.length === 0 && app.keepHistory}
  <div class="empty">
    <div class="icon-wrap"><Icon name="history" size={64} /></div>
    <p class="body-large">Videos you watch show up here.</p>
  </div>
{/if}

<Dialog bind:open={confirmClear} title="Clear history?">
  Every video comes off this list. Videos still pick up where you left off, and saved loops stay.
  {#snippet actions()}
    <button class="btn text" onclick={() => (confirmClear = false)}>Cancel</button>
    <button class="btn text" onclick={() => { confirmClear = false; app.clearHistory(); }}>Clear</button>
  {/snippet}
</Dialog>

<style>
  .row { display: flex; align-items: center; padding-right: 4px; }
  .row .list-item { flex: 1; min-width: 0; align-items: flex-start; }
</style>
