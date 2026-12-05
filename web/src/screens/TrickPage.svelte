<script lang="ts">
  import Dialog from '../components/Dialog.svelte';
  import Icon from '../components/Icon.svelte';
  import TopBar from '../components/TopBar.svelte';
  import VideoRow from '../components/VideoRow.svelte';
  import { app } from '../lib/app.svelte';
  import { plural } from '../lib/format';
  import { elementUrl, link, router, trickUrl } from '../lib/router.svelte';
  import { keyOf } from '../lib/tricks';

  let { key }: { key: string } = $props();
  const g = $derived(app.trickByKey.get(key));
  let renaming = $state(false);
  let name = $state('');
  /** The elements its videos mention, most mentioned first. */
  const elements = $derived.by(() => {
    const counts = new Map<string, number>();
    for (const i of g?.items ?? []) for (const k of new Set((i.video.elements ?? []).map((m) => m.element))) counts.set(k, (counts.get(k) ?? 0) + 1);
    return [...counts.entries()].sort((a, b) => b[1] - a[1]).map(([k]) => app.element(k)).filter((e) => e != null);
  });

  async function rename() {
    renaming = false;
    if (!g || !name.trim()) return;
    const to = name.trim();
    // An alias for each trick key the server named these videos with, so every video of the
    // trick follows, including ones imported later; videos the user named themselves follow too.
    const keys = new Set(g.items.filter((i) => i.state?.userTrick == null && i.video.trick).map((i) => keyOf(i.video.trick!)));
    for (const k of keys) await app.renameTrick(k, to);
    for (const i of g.items) if (i.state?.userTrick) await app.setUserTrick(i.video.id, to);
    // The trick's key follows its name.
    router.go(trickUrl(keyOf({ style: g.style, name: to })), true);
  }
</script>

<TopBar title={g?.name ?? 'Trick'} subtitle={g ? `${g.style} · ${plural(g.items.length, 'video')}` : undefined} back>
  {#snippet actions()}
    {#if g}<button class="icon-btn" onclick={() => { name = g.name; renaming = true; }} aria-label="Rename trick"><Icon name="edit" /></button>{/if}
  {/snippet}
</TopBar>

{#if !g}
  <div class="empty"><p class="body-large">This trick isn't in your library.</p></div>
{:else}
  {#if elements.length}
    <div class="chips elements">
      {#each elements as e (e.key)}<a class="chip" href={elementUrl(e.key)} onclick={link}>{e.name}</a>{/each}
    </div>
  {/if}
  {#each g.items as item (item.video.id)}<VideoRow {item} showTrick={false} />{/each}
{/if}

<Dialog bind:open={renaming} title="Rename trick">
  <p>Every video of this trick is listed under the new name, including ones added later.</p>
  <label class="field" style="--field-bg: var(--surface-container-high)">
    <input bind:value={name} onkeydown={(e) => e.key === 'Enter' && rename()} />
    <span class="label">Trick</span>
  </label>
  {#snippet actions()}
    <button class="btn text" onclick={() => (renaming = false)}>Cancel</button>
    <button class="btn text" disabled={!name.trim()} onclick={rename}>Save</button>
  {/snippet}
</Dialog>

<style>
  .elements { padding-bottom: 8px; }
  .chips a { text-decoration: none; }
</style>
