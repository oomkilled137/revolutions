<script lang="ts">
  import type { Snippet } from 'svelte';

  /** A Material 3 basic dialog on the native <dialog>: Escape and the scrim close it. */
  let { open = $bindable(false), title, children, actions, onclose }: {
    open?: boolean; title?: string; children?: Snippet; actions?: Snippet; onclose?: () => void;
  } = $props();
  let el: HTMLDialogElement | undefined = $state();

  $effect(() => {
    if (!el) return;
    if (open && !el.open) el.showModal();
    if (!open && el.open) el.close();
  });
</script>

<dialog bind:this={el} onclose={() => { open = false; onclose?.(); }} onclick={(e) => { if (e.target === el) open = false; }}>
  <div class="box">
    {#if title}<h2 class="headline-small">{title}</h2>{/if}
    <div class="content body-medium variant">{@render children?.()}</div>
    {#if actions}<div class="actions">{@render actions()}</div>{/if}
  </div>
</dialog>

<style>
  dialog {
    border: none; padding: 0; border-radius: var(--shape-xl); background: var(--surface-container-high); color: var(--on-surface);
    min-width: min(280px, calc(100vw - 48px)); max-width: min(560px, calc(100vw - 48px)); max-height: calc(100vh - 48px);
  }
  dialog::backdrop { background: var(--scrim); }
  .box { padding: 24px; display: flex; flex-direction: column; gap: 16px; max-height: calc(100vh - 48px); }
  h2 { margin: 0; color: var(--on-surface); }
  .content { overflow-y: auto; }
  .actions { display: flex; justify-content: flex-end; gap: 8px; flex-wrap: wrap; }
</style>
