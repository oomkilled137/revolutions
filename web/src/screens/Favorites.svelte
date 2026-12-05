<script lang="ts">
  import Icon from '../components/Icon.svelte';
  import TopBar from '../components/TopBar.svelte';
  import VideoRow from '../components/VideoRow.svelte';
  import { app } from '../lib/app.svelte';
  import { plural } from '../lib/format';
</script>

<TopBar title="Favorites" subtitle={plural(app.favorites.length, 'video')} />
{#each app.favorites as item (item.video.id)}<VideoRow {item} />{/each}
{#if app.favorites.length === 0}
  <div class="empty">
    <div class="icon-wrap"><Icon name="favoriteBorder" size={64} /></div>
    <p class="body-large">Tap the heart on a video to keep it here.</p>
  </div>
{/if}
