<script lang="ts">
  import Dialog from '../components/Dialog.svelte';
  import Icon from '../components/Icon.svelte';
  import ImportProgress from '../components/ImportProgress.svelte';
  import Menu from '../components/Menu.svelte';
  import TopBar from '../components/TopBar.svelte';
  import VideoRow from '../components/VideoRow.svelte';
  import { app } from '../lib/app.svelte';
  import { plural } from '../lib/format';
  import { more, PAGE } from '../lib/more';
  import { router } from '../lib/router.svelte';

  let { id }: { id: string } = $props();
  const channel = $derived(app.channels.find((c) => c.id === id));
  let onlyTutorials = $state(true);
  let limit = $state(PAGE);
  let confirm = $state(false);
  const all = $derived(app.items.filter((i) => i.video.channelId === id));
  const shown = $derived(onlyTutorials ? all.filter((i) => app.isTutorial(i)) : all);
  const loops = $derived(app.recentLoops.filter((l) => all.some((i) => i.video.id === l.videoId)).length);

  async function remove() {
    confirm = false;
    await app.unfollow(id);
    router.go('/channels', true);
  }
</script>

<TopBar title={channel?.title ?? 'Channel'} subtitle={plural(all.length, 'video')} back fallback="/channels">
  {#snippet actions()}
    {#if channel}
      <Menu>
        <a class="menu-item" href="https://www.youtube.com/channel/{id}" target="_blank" rel="noopener"><Icon name="openInNew" size={20} /> Open in YouTube</a>
        <button class="menu-item danger" onclick={() => (confirm = true)}><Icon name="delete" size={20} /> Remove channel</button>
      </Menu>
    {/if}
  {/snippet}
</TopBar>

{#if !channel}
  <div class="empty"><p class="body-large">This channel isn't in your library.</p></div>
{:else}
  {#if channel.importStatus !== 'ready'}<div class="pad"><ImportProgress channelId={id} /></div>{/if}
  <div class="chips">
    <button class="chip" class:selected={onlyTutorials} onclick={() => { onlyTutorials = !onlyTutorials; limit = PAGE; }} aria-pressed={onlyTutorials}>
      {#if onlyTutorials}<Icon name="check" size={18} />{/if}Tutorials only
    </button>
  </div>
  {#each shown.slice(0, limit) as item (item.video.id)}<VideoRow {item} />{/each}
  {#if limit < shown.length}<div use:more={() => (limit += PAGE)}></div>{/if}
{/if}

<Dialog bind:open={confirm} title="Remove {channel?.title}?">
  Its videos leave your library on every device. Your favorites{loops ? ` and ${plural(loops, 'saved loop')}` : ''} from it are kept, and come back if you add it again, which is instant.
  {#snippet actions()}
    <button class="btn text" onclick={() => (confirm = false)}>Cancel</button>
    <button class="btn text danger" onclick={remove}>Remove</button>
  {/snippet}
</Dialog>

<style>
  .pad { padding: 0 16px 8px; }
  .chips { padding-bottom: 8px; }
</style>
