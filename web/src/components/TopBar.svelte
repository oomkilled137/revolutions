<script lang="ts">
  import type { Snippet } from 'svelte';
  import { router } from '../lib/router.svelte';
  import Icon from './Icon.svelte';

  let { title, subtitle, back = false, fallback = '/', actions }: {
    title: string; subtitle?: string; back?: boolean; fallback?: string; actions?: Snippet;
  } = $props();
</script>

<header class="top-bar">
  {#if back}
    <button class="icon-btn" onclick={() => router.back(fallback)} aria-label="Back"><Icon name="back" /></button>
  {/if}
  <div class="titles" class:indent={!back}>
    <h1 class="title-large ellipsis">{title}</h1>
    {#if subtitle}<div class="body-medium variant ellipsis">{subtitle}</div>{/if}
  </div>
  <div class="actions">{@render actions?.()}</div>
</header>

<style>
  .top-bar {
    position: sticky; top: 0; z-index: 5; display: flex; align-items: center; gap: 4px;
    min-height: 64px; padding: 8px 4px; background: var(--surface);
  }
  .titles { flex: 1; min-width: 0; }
  .titles.indent { padding-left: 12px; }
  h1 { margin: 0; }
  .actions { display: flex; align-items: center; }
</style>
