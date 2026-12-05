<script lang="ts">
  import { onDestroy, onMount } from 'svelte';
  import Icon from '../components/Icon.svelte';
  import Menu from '../components/Menu.svelte';
  import Controls from '../components/player/Controls.svelte';
  import Panel from '../components/player/Panel.svelte';
  import SaveLoop from '../components/player/SaveLoop.svelte';
  import SpeedPicker from '../components/player/SpeedPicker.svelte';
  import { app } from '../lib/app.svelte';
  import { fmt } from '../lib/format';
  import { FRAME_AUTO_MS, LoopController, SKIP_SEC } from '../lib/loop.svelte';
  import { media } from '../lib/media.svelte';
  import { router } from '../lib/router.svelte';
  import { speedOf } from '../lib/speed';
  import { attach, playerError } from '../lib/youtube';

  let { videoId }: { videoId: string } = $props();

  const ctrl = new LoopController();
  const item = $derived(app.itemById.get(videoId));
  // Known to the library, or at least to the user's loops or history: otherwise the catalog
  // deleted it (#45) and it shows as unavailable.
  const known = $derived(item != null || app.loopsFor(videoId).length === 0);

  let page: HTMLDivElement | undefined = $state();
  let host: HTMLDivElement | undefined = $state();
  let error = $state<string | null>(null);
  let mirrored = $state(false);
  let fullscreen = $state(false);
  let saving = $state(false);
  let editing = $state<string | null>(null);
  let resumedAt = $state<number | null>(null);
  let detach: (() => void) | null = null;

  // Settings follow along (changed on another device mid-session too).
  $effect(() => { ctrl.defaultSpeed = app.defaultSpeed; ctrl.frameStep = app.frameStep; });

  // ---- The player --------------------------------------------------------------------------

  onMount(() => {
    if (!host || !item) return;
    const loopId = router.query.get('loop');
    const t = Number(router.query.get('t')) || 0;
    attach(host, videoId, ctrl, {
      onReady: () => {
        const loop = loopId ? app.sync?.mine.loops.get(loopId) : undefined;
        if (loop) {
          ctrl.playSaved({ startSec: loop.startSec, endSec: loop.endSec, loopId: loop.id }, speedOf(loop.lastRate) ?? app.defaultSpeed ?? ctrl.speed);
        } else if (t) ctrl.seek(t);
        else {
          const r = item?.state?.resumeSec;
          if (r && r > 5 && (!ctrl.duration || r < ctrl.duration - 10)) { ctrl.seek(r); resumedAt = r; }
        }
      },
      onError: (code) => { error = playerError(code); },
    }).then((d) => { detach = d; }).catch((e) => { error = e.message; });
  });

  // Frame by frame "playing": a frame a second.
  $effect(() => {
    if (!ctrl.frameMode || !ctrl.frameAuto) return;
    const i = setInterval(() => ctrl.stepFrames(1), FRAME_AUTO_MS);
    return () => clearInterval(i);
  });

  $effect(() => { if (ctrl.step !== 'off') resumedAt = null; });

  // ---- History, resume points and saved loops' use -----------------------------------------

  let playId: string | null = null;
  let startedAt = '';
  let watched = 0;
  let lastTick = 0;

  $effect(() => {
    if (!ctrl.isPlaying) return;
    if (!playId) {
      playId = crypto.randomUUID();
      startedAt = new Date().toISOString();
      app.markPlayed(videoId);
    }
    lastTick = performance.now();
    const i = setInterval(() => { const n = performance.now(); watched += (n - lastTick) / 1000; lastTick = n; }, 1000);
    return () => { clearInterval(i); watched += (performance.now() - lastTick) / 1000; };
  });

  let usedKey = '';
  $effect(() => {
    if (ctrl.step !== 'looping' || !ctrl.savedLoopId) return;
    const key = `${ctrl.savedLoopId}:${ctrl.speed.key}`;
    if (key === usedKey) return;
    usedKey = key;
    app.markLoopUsed(ctrl.savedLoopId, ctrl.speed.key);
  });

  /** Where to pick up next time, and this viewing for the history. */
  function remember() {
    if (!item || !playId) return;
    const t = ctrl.time;
    const resume = t > 5 && (!ctrl.duration || t < ctrl.duration - 10) ? Math.round(t * 10) / 10 : null;
    if (resume !== (item.state?.resumeSec ?? null)) app.setResume(videoId, resume);
    if (watched >= 3) app.recordPlay({ id: playId, videoId, loopId: ctrl.savedLoopId, startedAt, secondsWatched: Math.round(watched), speed: ctrl.speed.key, deleted: false });
  }

  const onHide = () => { if (document.visibilityState === 'hidden') remember(); };
  onMount(() => {
    document.addEventListener('visibilitychange', onHide);
    addEventListener('pagehide', remember);
  });
  onDestroy(() => {
    remember();
    document.removeEventListener('visibilitychange', onHide);
    removeEventListener('pagehide', remember);
    detach?.();
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  });

  // ---- Full screen -------------------------------------------------------------------------

  /** Full screen keeps the page scrollable, so the panel is still below the video (#27). */
  function toggleFullscreen() {
    if (document.fullscreenEnabled && page) {
      if (document.fullscreenElement) document.exitFullscreen();
      else page.requestFullscreen().catch(() => { fullscreen = !fullscreen; });
    } else fullscreen = !fullscreen; // iPhone Safari: no Fullscreen API for pages; fill the window.
  }

  onMount(() => {
    const sync = () => { fullscreen = document.fullscreenElement === page; };
    document.addEventListener('fullscreenchange', sync);
    return () => document.removeEventListener('fullscreenchange', sync);
  });

  // ---- Keyboard ----------------------------------------------------------------------------

  function onKey(e: KeyboardEvent) {
    const t = e.target as HTMLElement;
    if (e.ctrlKey || e.metaKey || e.altKey || t.closest('input, textarea, select, dialog[open]')) return;
    const handled = () => e.preventDefault();
    switch (e.key) {
      case ' ': case 'k': ctrl.togglePlay(); handled(); break;
      case 'ArrowLeft': ctrl.skip(-SKIP_SEC); handled(); break;
      case 'ArrowRight': ctrl.skip(SKIP_SEC); handled(); break;
      case ',': ctrl.frameButton(-1); handled(); break;
      case '.': ctrl.frameButton(1); handled(); break;
      case 'f': toggleFullscreen(); handled(); break;
      case 'm': mirrored = !mirrored; handled(); break;
      case 'r': if (ctrl.step === 'off') ctrl.start(); else ctrl.stop(); handled(); break;
      case 'a': if (ctrl.step === 'setA') ctrl.setA(); handled(); break;
      case 'b': if (ctrl.step === 'setB') ctrl.setB(); handled(); break;
      case 'Escape': if (ctrl.step !== 'off' && !fullscreen) ctrl.back(); break;
    }
  }

  // ---- Phone: the pull-up sheet ------------------------------------------------------------

  let topHeight = $state(0);
  let viewport = $state(typeof innerHeight === 'number' ? innerHeight : 800);
  const PEEK = 128;
  let expanded = $state(false);
  let drag = $state<{ startY: number; startOffset: number; offset: number } | null>(null);
  const sheetHeight = $derived(Math.max(PEEK, viewport - topHeight));
  const collapsedOffset = $derived(Math.max(0, sheetHeight - PEEK));
  const offset = $derived(drag ? drag.offset : expanded ? 0 : collapsedOffset);

  function dragStart(e: PointerEvent) {
    (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId);
    drag = { startY: e.clientY, startOffset: offset, offset };
  }
  function dragMove(e: PointerEvent) {
    if (!drag) return;
    drag.offset = Math.min(collapsedOffset, Math.max(0, drag.startOffset + e.clientY - drag.startY));
  }
  function dragEnd(e: PointerEvent) {
    if (!drag) return;
    const moved = Math.abs(e.clientY - drag.startY);
    expanded = moved < 6 ? !expanded : drag.offset < collapsedOffset / 2;
    drag = null;
  }
</script>

<svelte:window onkeydown={onKey} bind:innerHeight={viewport} />

<div class="player-page" class:compact={media.compact} class:fullscreen class:pseudo={fullscreen && !document.fullscreenEnabled} bind:this={page}>
  <div class="top" bind:clientHeight={topHeight}>
    {#if !fullscreen}
      <header class="bar">
        <button class="icon-btn light" onclick={() => router.back('/')} aria-label="Back"><Icon name="back" /></button>
        <div class="title title-medium ellipsis">{item?.video.title ?? 'Video unavailable'}</div>
        {#if item}
          <button class="icon-btn light" class:fav={item.state?.favorite} onclick={() => app.toggleFavorite(videoId)} aria-label={item.state?.favorite ? 'Remove from favorites' : 'Add to favorites'}>
            <Icon name={item.state?.favorite ? 'favorite' : 'favoriteBorder'} />
          </button>
        {/if}
        <Menu light>
          <a class="menu-item" href="https://www.youtube.com/watch?v={videoId}" target="_blank" rel="noopener"><Icon name="openInNew" size={20} /> Open in YouTube</a>
          <button class="menu-item" onclick={() => (mirrored = !mirrored)}><Icon name="flip" size={20} /> {mirrored ? 'Unmirror video' : 'Mirror video (left-handed)'}</button>
        </Menu>
      </header>
    {/if}

    <div class="stage">
      {#if item}
        <div class="video" class:mirrored bind:this={host}></div>
        <!-- Click toggles play, double click toggles full screen; the iframe takes no input. -->
        <button class="click-layer" aria-label={ctrl.isPlaying ? 'Pause' : 'Play'} onclick={() => ctrl.togglePlay()} ondblclick={toggleFullscreen}></button>
      {/if}
      {#if error || !item}
        <div class="problem">
          <Icon name="error" size={40} />
          <p class="body-large">{error ?? (known ? 'This video isn’t in your library.' : 'This video is no longer available. Your loops for it are kept.')}</p>
          <a class="btn" href="https://www.youtube.com/watch?v={videoId}" target="_blank" rel="noopener">Open in YouTube</a>
        </div>
      {/if}
      {#if resumedAt != null}
        <div class="resumed body-medium">
          Resumed at {fmt(resumedAt)}
          <button class="btn text" onclick={() => { ctrl.seek(0); resumedAt = null; }}>Start over</button>
        </div>
      {/if}
      {#if fullscreen && item}
        <div class="overlay-controls">
          <Controls {ctrl} onSave={() => (saving = true)} bind:mirrored {fullscreen} onFullscreen={toggleFullscreen} overlay />
        </div>
      {/if}
    </div>

    {#if !fullscreen && item}
      <Controls {ctrl} onSave={() => (saving = true)} bind:mirrored {fullscreen} onFullscreen={toggleFullscreen} />
    {/if}
  </div>

  {#if media.compact && !fullscreen}
    <section class="sheet" style:height="{sheetHeight}px" style:transform="translateY({offset}px)" class:dragging={drag != null} aria-label="Loops and sections">
      <div class="handle" role="button" tabindex="0" aria-label={expanded ? 'Collapse' : 'Expand'} aria-expanded={expanded}
        onpointerdown={dragStart} onpointermove={dragMove} onpointerup={dragEnd} onpointercancel={dragEnd}
        onkeydown={(e) => (e.key === 'Enter' || e.key === ' ') && (expanded = !expanded)}>
        <span class="grip"></span>
      </div>
      <div class="sheet-body" class:locked={!expanded}>
        <Panel {item} {videoId} {ctrl} onEdit={(id) => { editing = id; saving = true; }} />
      </div>
    </section>
  {:else}
    <section class="panel-wrap" aria-label="Loops and sections">
      {#if fullscreen}<div class="scroll-hint label-medium"><Icon name="expandMore" size={18} /> Scroll for loops and sections</div>{/if}
      <Panel {item} {videoId} {ctrl} onEdit={(id) => { editing = id; saving = true; }} />
    </section>
  {/if}
</div>

<SpeedPicker {ctrl} />
<SaveLoop bind:open={saving} bind:editing {ctrl} {videoId} />

<style>
  .player-page { min-height: 100vh; background: var(--surface); }
  .top { background: #000; color: #fff; }
  .compact .top { position: sticky; top: 0; z-index: 3; }
  .bar { display: flex; align-items: center; gap: 4px; height: 56px; padding: 0 4px; background: #141218; }
  .title { flex: 1; min-width: 0; padding: 0 8px; color: #e6e0e9; }
  .light { color: #e6e0e9; }
  .fav { color: #d0bcff; }

  /* Wide: the video as large as fits with the controls and the top of the panel in view. */
  .stage { position: relative; width: 100%; aspect-ratio: 16 / 9; max-height: calc(100vh - 56px - 120px - 140px); min-height: 200px; background: #000; overflow: hidden; }
  .compact .stage { max-height: 45vh; min-height: 0; }
  .video { position: absolute; inset: 0; }
  .video :global(iframe) { width: 100%; height: 100%; border: 0; display: block; }
  .video.mirrored { transform: scaleX(-1); }
  .click-layer { position: absolute; inset: 0; border: none; background: transparent; cursor: pointer; padding: 0; }
  .click-layer:focus-visible { outline-offset: -3px; }
  .problem { position: absolute; inset: 0; display: grid; place-content: center; justify-items: center; gap: 12px; padding: 24px; text-align: center; background: #141218; color: #e6e0e9; }
  .problem .btn { --primary: #d0bcff; --on-primary: #381e72; }
  .resumed { position: absolute; left: 12px; bottom: 12px; display: flex; align-items: center; gap: 4px; padding: 0 4px 0 12px; border-radius: var(--shape-s); background: rgb(0 0 0 / 0.7); color: #fff; }
  .resumed .btn { color: #d0bcff; }

  /* Full screen: the video fills the screen, the controls sit over it, and the page still scrolls. */
  .fullscreen { height: 100vh; overflow-y: auto; }
  .fullscreen.pseudo { position: fixed; inset: 0; z-index: 100; }
  .fullscreen .stage { aspect-ratio: auto; height: 100vh; max-height: none; }
  .overlay-controls { position: absolute; left: 0; right: 0; bottom: 0; opacity: 0; transition: opacity 0.2s; }
  .stage:hover .overlay-controls, .overlay-controls:focus-within { opacity: 1; }
  .scroll-hint { display: flex; align-items: center; justify-content: center; gap: 4px; padding: 8px; color: var(--on-surface-variant); }

  .panel-wrap { max-width: 1100px; margin: 0 auto; background: var(--surface); }

  /* Phone: the panel is a sheet pulled up over the page, as in the app. */
  .sheet {
    position: fixed; left: 0; right: 0; bottom: 0; z-index: 4; display: flex; flex-direction: column;
    background: var(--surface-container-low); border-radius: var(--shape-xl) var(--shape-xl) 0 0; box-shadow: var(--elevation-3);
    transition: transform 0.25s cubic-bezier(0.2, 0, 0, 1);
  }
  .sheet.dragging { transition: none; }
  .handle { display: grid; place-items: center; height: 28px; flex: none; cursor: grab; touch-action: none; }
  .grip { width: 32px; height: 4px; border-radius: 2px; background: var(--on-surface-variant); opacity: 0.4; }
  .sheet-body { flex: 1; overflow-y: auto; overscroll-behavior: contain; }
  .sheet-body.locked { overflow: hidden; }
</style>
