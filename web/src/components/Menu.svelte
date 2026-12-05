<script lang="ts">
  import type { Snippet } from 'svelte';
  import Icon from './Icon.svelte';

  /** An overflow menu (⋮). Items are buttons with class "menu-item"; picking one closes it. */
  let { children, label = 'More', light = false }: { children: Snippet; label?: string; light?: boolean } = $props();
  let open = $state(false);
  let root: HTMLDivElement | undefined = $state();
  let up = $state(false);

  function toggle(e: MouseEvent) {
    e.stopPropagation();
    e.preventDefault();
    if (!open) up = (root?.getBoundingClientRect().bottom ?? 0) > innerHeight - 260;
    open = !open;
  }

  $effect(() => {
    if (!open) return;
    const close = (e: Event) => { if (!root?.contains(e.target as Node) || (e.target as Element).closest('.menu-item')) open = false; };
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') open = false; };
    setTimeout(() => document.addEventListener('click', close));
    document.addEventListener('keydown', key);
    return () => { document.removeEventListener('click', close); document.removeEventListener('keydown', key); };
  });
</script>

<div class="menu-root" bind:this={root}>
  <button class="icon-btn" class:light onclick={toggle} aria-label={label} aria-haspopup="menu" aria-expanded={open}><Icon name="more" /></button>
  {#if open}
    <div class="menu" class:up role="menu">{@render children()}</div>
  {/if}
</div>

<style>
  .menu-root { position: relative; }
  .light { color: #fff; }
  .menu {
    position: absolute; right: 0; top: 100%; z-index: 20; min-width: 200px; padding: 8px 0;
    background: var(--surface-container); border-radius: var(--shape-xs); box-shadow: var(--elevation-2);
  }
  .menu.up { top: auto; bottom: 100%; }
  .menu :global(.menu-item) {
    display: flex; align-items: center; gap: 12px; width: 100%; height: 48px; padding: 0 16px; border: none;
    background: transparent; color: var(--on-surface); text-align: left; cursor: pointer; white-space: nowrap; text-decoration: none;
    font: 400 14px/20px var(--font);
  }
  .menu :global(.menu-item:hover) { background: color-mix(in srgb, var(--on-surface) 8%, transparent); }
  .menu :global(.menu-item.danger) { color: var(--error); }
</style>
