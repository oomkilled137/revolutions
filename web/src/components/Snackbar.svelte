<script lang="ts">
  import { app } from '../lib/app.svelte';

  $effect(() => {
    if (!app.message) return;
    const t = setTimeout(() => (app.message = null), 4000);
    return () => clearTimeout(t);
  });
</script>

{#if app.message}
  <div class="snackbar body-medium" role="status">
    <span>{app.message}</span>
    <button class="btn text" onclick={() => (app.message = null)}>OK</button>
  </div>
{/if}

<style>
  .snackbar {
    position: fixed; left: 50%; bottom: 96px; transform: translateX(-50%); z-index: 50;
    display: flex; align-items: center; gap: 8px; min-width: min(344px, calc(100vw - 32px)); max-width: 560px;
    padding: 4px 8px 4px 16px; border-radius: var(--shape-xs); background: var(--inverse-surface); color: var(--inverse-on-surface); box-shadow: var(--elevation-3);
  }
  span { flex: 1; padding: 10px 0; }
  .btn.text { color: var(--inverse-primary); }
</style>
