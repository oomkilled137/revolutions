<script lang="ts">
  import Dialog from '../Dialog.svelte';
  import { app } from '../../lib/app.svelte';
  import { fmt } from '../../lib/format';
  import type { LoopController } from '../../lib/loop.svelte';

  /** Saves A–B as a loop, or renames / updates the saved one being practised. */
  let { open = $bindable(false), ctrl, videoId, editing = $bindable<string | null>(null) }: {
    open?: boolean; ctrl: LoopController; videoId: string; editing?: string | null;
  } = $props();

  let label = $state('');
  const existing = $derived(editing ? app.sync?.mine.loops.get(editing) : ctrl.savedLoopId ? app.sync?.mine.loops.get(ctrl.savedLoopId) : undefined);
  const start = $derived(editing && existing ? existing.startSec : ctrl.a ?? 0);
  const end = $derived(editing && existing ? existing.endSec : ctrl.b);
  $effect(() => { if (open) label = existing?.label ?? ''; });

  async function save(asNew: boolean) {
    open = false;
    const keep = editing && existing;
    const row = await app.saveLoop({
      id: asNew ? undefined : existing?.id,
      videoId,
      label: label.trim(),
      startSec: keep ? existing.startSec : start,
      endSec: keep ? existing.endSec : end,
      lastRate: ctrl.speed.key,
      lastUsedAt: new Date().toISOString(),
    });
    if (!editing) ctrl.savedLoopId = row.id;
    editing = null;
    app.toast(asNew || !existing ? 'Loop saved' : 'Loop updated');
  }
</script>

<Dialog bind:open title={editing ? 'Rename loop' : `Save loop ${fmt(start)} – ${end != null ? fmt(end) : 'end'}`} onclose={() => (editing = null)}>
  <label class="field" style="--field-bg: var(--surface-container-high)">
    <input bind:value={label} placeholder="e.g. Trapeze catch" onkeydown={(e) => e.key === 'Enter' && save(false)} />
    <span class="label">Name</span>
  </label>
  {#snippet actions()}
    <button class="btn text" onclick={() => (open = false)}>Cancel</button>
    {#if existing && !editing}<button class="btn text" onclick={() => save(true)}>Save as new</button>{/if}
    <button class="btn text" onclick={() => save(false)}>{existing && !editing ? 'Update' : 'Save'}</button>
  {/snippet}
</Dialog>
