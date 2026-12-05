<script lang="ts">
  import { app } from '../lib/app.svelte';
  import { fmt } from '../lib/format';
  import { link, watchUrl } from '../lib/router.svelte';
  import { speedOf } from '../lib/speed';
  import Thumb from './Thumb.svelte';

  /** Recent saved loops, newest first: one tap opens the video looping at the last speed. */
  const loops = $derived(app.recentLoops.slice(0, 20));
</script>

{#if loops.length}
  <div class="section-header">Recent loops</div>
  <div class="strip">
    {#each loops as l (l.id)}
      {@const item = app.itemById.get(l.videoId)}
      <a class="loop card outlined" href={watchUrl(l.videoId, { loop: l.id })} onclick={link}>
        <Thumb url={item?.video.thumbnailUrl} width={168} unavailable={!item} />
        <div class="meta">
          <div class="title-small ellipsis">{l.label || item?.trick?.name || 'Loop'}</div>
          <div class="body-small variant ellipsis">{fmt(l.startSec)} – {l.endSec != null ? fmt(l.endSec) : 'end'}{l.lastRate ? ' · ' + (speedOf(l.lastRate)?.label ?? '') : ''}</div>
          {#if !item}<div class="body-small variant">Video unavailable</div>{/if}
        </div>
      </a>
    {/each}
  </div>
{/if}

<style>
  .strip { display: flex; gap: 12px; overflow-x: auto; padding: 0 16px 8px; scrollbar-width: thin; }
  .loop { flex: none; width: 170px; color: inherit; text-decoration: none; border-radius: var(--shape-m); }
  .loop :global(.thumb) { border-radius: 0; }
  .meta { padding: 8px; }
</style>
