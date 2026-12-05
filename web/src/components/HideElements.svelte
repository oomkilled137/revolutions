<script lang="ts">
  import { app } from '../lib/app.svelte';
  import Dialog from './Dialog.svelte';
  import Icon from './Icon.svelte';

  /** "Hide tricks with…" (ElementsUi's HideElementsChip): elements whose tricks the lists leave out. */
  let open = $state(false);
  let picked = $state(new Set<string>());
  const count = $derived(app.sync?.mine.hiddenElements.size ?? 0);
  const sections = $derived(
    (['Mount', 'Combo', 'Element'] as const).map((kind) => ({
      kind,
      items: app.elements.filter((e) => e.kind === kind && !e.type),
    })),
  );

  function show() {
    picked = new Set(app.sync?.mine.hiddenElements.keys() ?? []);
    open = true;
  }

  function toggle(key: string) {
    const next = new Set(picked);
    if (next.has(key)) next.delete(key); else next.add(key);
    picked = next;
  }
</script>

<button class="chip" class:selected={count > 0} onclick={show} disabled={app.elements.length === 0}>
  {#if count > 0}<Icon name="check" size={18} />{/if}
  <Icon name="visibilityOff" size={18} />
  {count > 0 ? `Hiding ${count}` : 'Hide…'}
</button>

<Dialog bind:open title="Hide tricks with…">
  {#each sections as s (s.kind)}
    {#if s.items.length}
      <div class="section-header">{s.kind === 'Element' ? 'Elements' : s.kind + 's'}</div>
      <div class="grid">
        {#each s.items as e (e.key)}
          <button class="chip" class:selected={picked.has(e.key)} onclick={() => toggle(e.key)}>
            {#if picked.has(e.key)}<Icon name="check" size={18} />{/if}{e.name}
          </button>
        {/each}
      </div>
    {/if}
  {/each}
  {#snippet actions()}
    <button class="btn text" disabled={picked.size === 0} onclick={() => (picked = new Set())}>Show all</button>
    <button class="btn text" onclick={() => { app.setHidden(picked); open = false; }}>Done</button>
  {/snippet}
</Dialog>

<style>
  .grid { display: flex; flex-wrap: wrap; gap: 8px; padding: 0 0 8px; }
  .section-header { padding-left: 0; }
</style>
