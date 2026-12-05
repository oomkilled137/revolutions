<script lang="ts">
  import Dialog from '../Dialog.svelte';
  import Icon from '../Icon.svelte';
  import type { LoopController } from '../../lib/loop.svelte';
  import { SPEEDS } from '../../lib/speed';

  /** The speed picker: from the speed button, or by itself in Revolution's speed step. */
  let { ctrl }: { ctrl: LoopController } = $props();
  let open = $state(false);
  $effect(() => { open = ctrl.pickingSpeed; });
</script>

<Dialog bind:open title={ctrl.step === 'speed' ? 'Loop at which speed?' : 'Speed'} onclose={() => { if (ctrl.pickingSpeed) ctrl.closeSpeedPicker(); }}>
  <div class="speeds">
    {#each [...SPEEDS].reverse() as s (s.key)}
      <button class="list-item clickable" onclick={() => ctrl.pickSpeed(s)} aria-current={ctrl.speed.key === s.key}>
        <span class="check">{#if ctrl.speed.key === s.key}<Icon name="check" />{/if}</span>
        <span class="text body-large">{s.label}</span>
      </button>
    {/each}
  </div>
  {#if ctrl.step === 'speed'}<p class="body-small">Frame by frame moves one frame a second; the frame buttons move {ctrl.frameStep} at a time.</p>{/if}
</Dialog>

<style>
  .speeds { margin: 0 -24px; }
  .list-item { color: var(--on-surface); }
  .check { width: 24px; color: var(--primary); }
</style>
