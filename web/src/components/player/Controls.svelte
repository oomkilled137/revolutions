<script lang="ts">
  import Icon from '../Icon.svelte';
  import YoyoIcon from '../YoyoIcon.svelte';
  import { fmt, fmtFine } from '../../lib/format';
  import type { LoopController } from '../../lib/loop.svelte';

  /**
   * The controls under the video (FullscreenControls and RevolutionAction in the app): the seek
   * bar and time; play/pause with the frame buttons beside it while paused; the Revolution
   * button, which becomes each step's button (Set A, Set B, Stop) with Cancel or Back beside it;
   * A and B with their nudges; speed; Save while looping; mirror and fullscreen.
   */
  let { ctrl, onSave, mirrored = $bindable(false), fullscreen, onFullscreen, overlay = false }: {
    ctrl: LoopController; onSave: () => void; mirrored?: boolean; fullscreen: boolean; onFullscreen: () => void; overlay?: boolean;
  } = $props();

  let dragging = $state<number | null>(null);
  const now = $derived(dragging ?? ctrl.time);
  const time = $derived(ctrl.frameMode ? fmtFine(now) : fmt(now));
  const max = $derived(Math.max(ctrl.duration, 1));
  const pct = (t: number | null) => (t == null ? 0 : (t / max) * 100);
  const frames = $derived(ctrl.frameStep === 1 ? 'frame' : 'frames');
</script>

<div class="controls" class:overlay>
  <div class="seek">
    <span class="label-medium time">{time}</span>
    <div class="track-wrap">
      {#if ctrl.a != null && ctrl.b != null}
        <div class="range" style:left="{pct(ctrl.a)}%" style:width="{pct(ctrl.b) - pct(ctrl.a)}%"></div>
      {/if}
      <input
        type="range" min="0" max={max} step="0.01" value={now} aria-label="Seek"
        style:--pct="{pct(now)}%"
        oninput={(e) => (dragging = Number(e.currentTarget.value))}
        onchange={(e) => { ctrl.seek(Number(e.currentTarget.value)); dragging = null; }}
      />
    </div>
    <span class="label-medium time variant">{fmt(ctrl.duration)}</span>
  </div>

  <div class="row">
    <div class="group">
      {#if !ctrl.isPlaying}
        <button class="frame icon-btn" onclick={() => ctrl.frameButton(-1)} aria-label="Back {ctrl.frameStep} {frames}" title="Back {ctrl.frameStep} {frames} (,)">
          <span class="title-small">−{ctrl.frameStep}</span><span class="label-small">{frames}</span>
        </button>
      {/if}
      <button class="icon-btn filled play" onclick={() => ctrl.togglePlay()} aria-label={ctrl.isPlaying ? 'Pause' : 'Play'} title="Play/pause (space)">
        <Icon name={ctrl.isPlaying ? 'pause' : 'play'} size={28} />
      </button>
      {#if !ctrl.isPlaying}
        <button class="frame icon-btn" onclick={() => ctrl.frameButton(1)} aria-label="Forward {ctrl.frameStep} {frames}" title="Forward {ctrl.frameStep} {frames} (.)">
          <span class="title-small">+{ctrl.frameStep}</span><span class="label-small">{frames}</span>
        </button>
      {/if}
    </div>

    <div class="group revolution">
      {#if ctrl.step === 'off'}
        <button class="btn step" onclick={() => ctrl.start()} title="Revolution: loop a part (R)"><YoyoIcon size={32} /> Revolution</button>
      {:else if ctrl.step === 'setA'}
        <button class="btn step" onclick={() => ctrl.setA()} title="Set A (A)"><span class="two"><span class="title-medium">Set A</span><span class="label-small">{fmt(ctrl.time)}</span></span></button>
        <button class="btn tonal" onclick={() => ctrl.stop()}>Cancel</button>
      {:else if ctrl.step === 'setB'}
        <button class="btn step" onclick={() => ctrl.setB()} disabled={!ctrl.canSetB} title="Set B (B)"><span class="two"><span class="title-medium">Set B</span><span class="label-small">{fmt(ctrl.time)}</span></span></button>
        <button class="btn tonal" onclick={() => ctrl.back()}>Back</button>
      {:else if ctrl.step === 'speed'}
        <button class="btn tonal" onclick={() => ctrl.back()}>Back</button>
      {:else}
        <button class="btn step" onclick={() => ctrl.stop()}><Icon name="stop" /> Stop</button>
      {/if}
    </div>

    {#if ctrl.a != null && (ctrl.step === 'setB' || ctrl.step === 'speed' || ctrl.step === 'looping')}
      <div class="group ends">
        <div class="end">
          <button class="icon-btn" onclick={() => ctrl.nudgeA(-1)} aria-label="A earlier"><Icon name="remove" size={20} /></button>
          <span class="end-label"><span class="label-small variant">A</span><span class="label-large">{fmt(ctrl.a)}</span></span>
          <button class="icon-btn" onclick={() => ctrl.nudgeA(1)} aria-label="A later"><Icon name="add" size={20} /></button>
        </div>
        {#if ctrl.b != null && ctrl.step !== 'setB'}
          <div class="end">
            <button class="icon-btn" onclick={() => ctrl.nudgeB(-1)} aria-label="B earlier"><Icon name="remove" size={20} /></button>
            <span class="end-label"><span class="label-small variant">B</span><span class="label-large">{fmt(ctrl.b)}</span></span>
            <button class="icon-btn" onclick={() => ctrl.nudgeB(1)} aria-label="B later"><Icon name="add" size={20} /></button>
          </div>
        {/if}
      </div>
    {/if}

    <div class="group tools">
      {#if ctrl.step === 'looping' || (ctrl.step === 'off' && ctrl.a != null && ctrl.b != null)}
        <button class="icon-btn" onclick={onSave} aria-label="Save loop" title="Save loop"><Icon name="bookmarkAdd" /></button>
      {/if}
      <button class="btn outlined speed" onclick={() => ctrl.openSpeedPicker()} aria-label="Speed: {ctrl.speed.label}" title="Speed">
        <Icon name="speed" size={18} /> {ctrl.speed.key === 'FRAMES' ? 'Frames' : ctrl.speed.label}
      </button>
      <button class="icon-btn" class:selected={mirrored} onclick={() => (mirrored = !mirrored)} aria-pressed={mirrored} aria-label="Mirror video (left-handed)" title="Mirror (M)"><Icon name="flip" /></button>
      <button class="icon-btn" onclick={onFullscreen} aria-label={fullscreen ? 'Exit full screen' : 'Full screen'} title="Full screen (F)"><Icon name={fullscreen ? 'fullscreenExit' : 'fullscreen'} /></button>
    </div>
  </div>
</div>

<style>
  .controls { display: flex; flex-direction: column; gap: 4px; padding: 8px 12px 12px; background: #141218; color: #e6e0e9; }
  .controls.overlay { background: linear-gradient(transparent, rgb(0 0 0 / 0.75) 30%); padding-top: 24px; }
  .variant { color: #cac4d0; }
  .seek { display: flex; align-items: center; gap: 12px; }
  .time { min-width: 52px; font-variant-numeric: tabular-nums; }
  .time.variant { text-align: right; }
  .track-wrap { position: relative; flex: 1; height: 32px; display: flex; align-items: center; }
  .range { position: absolute; height: 12px; top: 10px; background: rgb(208 188 255 / 0.35); border-radius: 6px; pointer-events: none; }
  input[type='range'] { -webkit-appearance: none; appearance: none; width: 100%; height: 32px; background: transparent; margin: 0; cursor: pointer; position: relative; }
  input[type='range']::-webkit-slider-runnable-track { height: 4px; border-radius: 2px; background: linear-gradient(to right, #d0bcff var(--pct), #4a4458 var(--pct)); }
  input[type='range']::-moz-range-track { height: 4px; border-radius: 2px; background: #4a4458; }
  input[type='range']::-moz-range-progress { height: 4px; border-radius: 2px; background: #d0bcff; }
  input[type='range']::-webkit-slider-thumb { -webkit-appearance: none; width: 4px; height: 24px; margin-top: -10px; border-radius: 2px; background: #d0bcff; }
  input[type='range']::-moz-range-thumb { width: 4px; height: 24px; border: none; border-radius: 2px; background: #d0bcff; }

  .row { display: flex; align-items: center; gap: 8px 16px; flex-wrap: wrap; }
  .group { display: flex; align-items: center; gap: 8px; }
  .tools { margin-left: auto; }
  .icon-btn { color: #e6e0e9; }
  .icon-btn.selected { color: #d0bcff; }
  .icon-btn.filled { background: #d0bcff; color: #381e72; }
  .play { width: 48px; height: 48px; }
  .frame { width: 52px; height: 48px; display: flex; flex-direction: column; line-height: 1.1; border-radius: var(--shape-m); }
  .frame .label-small { font-size: 10px; line-height: 12px; }
  .btn { --primary: #d0bcff; --on-primary: #381e72; }
  .btn.step { min-width: 150px; height: 48px; background: #d0bcff; color: #381e72; }
  .btn.step:disabled { background: rgb(255 255 255 / 0.12); color: rgb(255 255 255 / 0.4); }
  .btn.tonal { background: #4a4458; color: #e8def8; }
  .btn.outlined { color: #e6e0e9; border-color: #938f99; padding: 0 16px; }
  .two { display: flex; flex-direction: column; align-items: center; line-height: 1.15; }
  .ends { gap: 16px; }
  .end { display: flex; align-items: center; background: rgb(255 255 255 / 0.08); border-radius: var(--shape-full); }
  .end .icon-btn { width: 36px; height: 36px; }
  .end-label { display: flex; flex-direction: column; align-items: center; min-width: 52px; line-height: 1.1; font-variant-numeric: tabular-nums; }

  @media (max-width: 699px) {
    .controls { padding: 4px 8px 8px; }
    .tools { margin-left: 0; width: 100%; justify-content: flex-end; }
    .btn.step { min-width: 0; }
    .revolution { flex: 1; justify-content: center; }
  }
</style>
