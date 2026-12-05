import type { LoopController, Player } from './loop.svelte';

/** The parts of the YouTube IFrame Player API the app uses. */
interface YTPlayer {
  playVideo(): void;
  pauseVideo(): void;
  seekTo(sec: number, allowSeekAhead: boolean): void;
  setPlaybackRate(rate: number): void;
  getCurrentTime(): number;
  getDuration(): number;
  getPlayerState(): number;
  destroy(): void;
}
interface YTNamespace {
  Player: new (el: HTMLElement, opts: Record<string, unknown>) => YTPlayer;
  PlayerState: { PLAYING: number; BUFFERING: number; ENDED: number; PAUSED: number };
}

let loading: Promise<YTNamespace> | null = null;

function loadApi(): Promise<YTNamespace> {
  const w = window as unknown as { YT?: YTNamespace & { loaded?: number }; onYouTubeIframeAPIReady?: () => void };
  if (w.YT?.Player) return Promise.resolve(w.YT);
  loading ??= new Promise((resolve, reject) => {
    const prev = w.onYouTubeIframeAPIReady;
    w.onYouTubeIframeAPIReady = () => { prev?.(); resolve(w.YT!); };
    const s = document.createElement('script');
    s.src = 'https://www.youtube.com/iframe_api';
    s.onerror = () => { loading = null; reject(new Error("Couldn't load YouTube's player.")); };
    document.head.appendChild(s);
  });
  return loading;
}

/** Why YouTube won't play a video (onError's codes), in words. */
export function playerError(code: number): string {
  switch (code) {
    case 2: return 'YouTube says this video link is wrong.';
    case 5: return "This browser can't play this video.";
    case 100: return 'This video was removed or made private.';
    case 101: case 150: return "This video's owner doesn't allow playing it outside YouTube.";
    default: return "YouTube couldn't play this video.";
  }
}

/**
 * Puts a YouTube player in [el] and connects it to [ctrl]: time updates every animation frame
 * while playing (the app gets them every 100 ms; finer here makes loops tighter), state changes,
 * and errors. Returns a function that removes it.
 */
export async function attach(el: HTMLElement, videoId: string, ctrl: LoopController, opts: { start?: number; onReady?: () => void; onError?: (code: number) => void; onEnded?: () => void }) {
  const YT = await loadApi();
  let raf = 0;
  let destroyed = false;
  const target = document.createElement('div');
  el.replaceChildren(target);

  const yt: YTPlayer = new YT.Player(target, {
    videoId,
    width: '100%',
    height: '100%',
    playerVars: {
      autoplay: 1,
      playsinline: 1,
      controls: 0,
      disablekb: 1,
      rel: 0,
      iv_load_policy: 3,
      fs: 0,
      start: opts.start ? Math.floor(opts.start) : undefined,
      origin: location.origin,
    },
    events: {
      onReady: () => {
        if (destroyed) return;
        ctrl.duration = yt.getDuration() || 0;
        yt.setPlaybackRate(ctrl.rate);
        opts.onReady?.();
      },
      onStateChange: (e: { data: number }) => {
        const playing = e.data === YT.PlayerState.PLAYING || e.data === YT.PlayerState.BUFFERING;
        ctrl.onPlaying(playing);
        if (!ctrl.duration) ctrl.duration = yt.getDuration() || 0;
        if (e.data === YT.PlayerState.ENDED) opts.onEnded?.();
        cancelAnimationFrame(raf);
        if (playing) tick();
        else ctrl.onTime(yt.getCurrentTime());
      },
      onError: (e: { data: number }) => opts.onError?.(e.data),
    },
  });

  const tick = () => {
    if (destroyed) return;
    ctrl.onTime(yt.getCurrentTime());
    raf = requestAnimationFrame(tick);
  };

  const player: Player = {
    play: () => yt.playVideo(),
    pause: () => yt.pauseVideo(),
    seekTo: (sec) => yt.seekTo(sec, true),
    setPlaybackRate: (rate) => yt.setPlaybackRate(rate),
  };
  ctrl.player = player;

  return () => {
    destroyed = true;
    cancelAnimationFrame(raf);
    ctrl.player = null;
    try { yt.destroy(); } catch { /* already gone */ }
  };
}
