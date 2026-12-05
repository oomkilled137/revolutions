<script lang="ts">
  import { clock } from '../lib/format';

  let { url, duration, width = 160, unavailable = false }: { url?: string | null; duration?: number | null; width?: number; unavailable?: boolean } = $props();
</script>

<div class="thumb" style:width="{width}px">
  {#if url && !unavailable}
    <img src={url} alt="" loading="lazy" referrerpolicy="no-referrer" />
  {:else}
    <div class="none label-small">{unavailable ? 'Unavailable' : ''}</div>
  {/if}
  {#if duration}<span class="duration label-small">{clock(duration)}</span>{/if}
</div>

<style>
  .thumb { position: relative; flex: none; aspect-ratio: 16 / 9; border-radius: var(--shape-s); overflow: hidden; background: var(--surface-container-highest); }
  img { width: 100%; height: 100%; object-fit: cover; }
  .none { display: grid; place-items: center; height: 100%; color: var(--on-surface-variant); }
  .duration { position: absolute; right: 4px; bottom: 4px; padding: 0 4px; border-radius: 4px; background: rgb(0 0 0 / 0.8); color: #fff; }
</style>
