<script lang="ts">
  import Icon from '../components/Icon.svelte';
  import ImportProgress from '../components/ImportProgress.svelte';
  import TopBar from '../components/TopBar.svelte';
  import { app } from '../lib/app.svelte';
  import { count, plural } from '../lib/format';
  import { channelUrl, link } from '../lib/router.svelte';

  const tutorialsOf = $derived.by(() => {
    const m = new Map<string, number>();
    for (const i of app.items) if (app.isTutorial(i)) m.set(i.video.channelId, (m.get(i.video.channelId) ?? 0) + 1);
    return m;
  });
</script>

<TopBar title="Channels" subtitle={plural(app.channels.length, 'channel')}>
  {#snippet actions()}
    <a class="btn tonal icon-left" href="/channels/add" onclick={link}><Icon name="add" size={18} /> Add</a>
  {/snippet}
</TopBar>

<div class="grid">
  {#each app.channels as c (c.id)}
    <a class="card outlined channel" href={channelUrl(c.id)} onclick={link}>
      {#if c.thumbnailUrl}<img src={c.thumbnailUrl} alt="" referrerpolicy="no-referrer" loading="lazy" />{:else}<div class="avatar"><Icon name="subscriptions" /></div>{/if}
      <div class="text">
        <div class="title-medium ellipsis">{c.title}</div>
        <div class="body-medium variant">{count(c.videoCount)} videos · {count(tutorialsOf.get(c.id) ?? 0)} tutorials</div>
        {#if c.importStatus !== 'ready'}<ImportProgress channelId={c.id} />{/if}
      </div>
    </a>
  {/each}
</div>
{#if app.channels.length === 0}
  <div class="empty">
    <div class="icon-wrap"><Icon name="subscriptions" size={64} /></div>
    <p class="body-large">No channels yet.</p>
    <a class="btn" href="/channels/add" onclick={link}>Choose channels</a>
  </div>
{/if}

<style>
  .grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 12px; padding: 8px 16px 16px; }
  .channel { display: flex; align-items: center; gap: 16px; padding: 16px; color: inherit; text-decoration: none; }
  img, .avatar { width: 56px; height: 56px; border-radius: 50%; flex: none; object-fit: cover; }
  .avatar { display: grid; place-items: center; background: var(--secondary-container); color: var(--on-secondary-container); }
  .text { min-width: 0; flex: 1; }
</style>
