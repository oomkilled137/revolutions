<script lang="ts">
  import { app, type Item } from '../lib/app.svelte';
  import Dialog from './Dialog.svelte';

  /** Changes one video's trick (TrickScreen's dialog): a name, "Not one trick", or automatic. */
  let { open = $bindable(false), item }: { open?: boolean; item: Item } = $props();
  let text = $state('');
  $effect(() => { if (open) text = item.trick?.name ?? ''; });
  const auto = $derived(item.video.trick?.name);

  async function save(value: string | null) {
    open = false;
    await app.setUserTrick(item.video.id, value);
  }
</script>

<Dialog bind:open title="Change trick">
  <p class="clamp2">{item.video.title}</p>
  <label class="field" style="--field-bg: var(--surface-container-high)">
    <input bind:value={text} onkeydown={(e) => { if (e.key === 'Enter' && text.trim()) save(text.trim()); }} />
    <span class="label">Trick</span>
  </label>
  {#snippet actions()}
    <button class="btn text" onclick={() => save('')}>Not one trick</button>
    {#if item.state?.userTrick != null}<button class="btn text" onclick={() => save(null)}>Automatic{auto ? ` (${auto})` : ''}</button>{/if}
    <button class="btn text" onclick={() => (open = false)}>Cancel</button>
    <button class="btn text" disabled={!text.trim()} onclick={() => save(text.trim())}>Save</button>
  {/snippet}
</Dialog>
