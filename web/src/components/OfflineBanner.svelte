<script lang="ts">
  import { app } from '../lib/app.svelte';
  import { ago } from '../lib/format';
  import Icon from './Icon.svelte';
</script>

{#if app.offline || app.expired}
  <div class="banner body-medium" role="status">
    <Icon name="cloudOff" size={20} />
    <span>
      {#if app.expired}
        Your saved copy is over a week old, so its videos were cleared. They come back when the server is reachable.
      {:else}
        Can't reach the server. Showing your saved copy{app.lastSyncAt ? ` from ${ago(app.lastSyncAt)}` : ''}.
      {/if}
      {#if app.pending > 0}{app.pending === 1 ? ' 1 change is' : ` ${app.pending} changes are`} waiting to sync.{/if}
    </span>
    <button class="btn text" onclick={() => app.syncNow()}>Retry</button>
  </div>
{/if}

<style>
  .banner {
    display: flex; align-items: center; gap: 12px; padding: 4px 8px 4px 16px;
    background: var(--tertiary-container); color: var(--on-tertiary-container);
  }
  span { flex: 1; }
  .btn.text { color: inherit; }
</style>
