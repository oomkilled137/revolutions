import { FRAMES, speedOfRate, type Speed } from './speed';

/** What the controller needs from a player (the YouTube IFrame player, or a test's fake). */
export interface Player {
  play(): void;
  pause(): void;
  seekTo(sec: number): void;
  setPlaybackRate(rate: number): void;
}

export type Step = 'off' | 'setA' | 'setB' | 'speed' | 'looping';

/** Shortest loop allowed, in seconds; shorter ones jump back before the player settles. */
export const MIN_LOOP_SEC = 0.3;
const NUDGE_SEC = 0.5;
/** When B is nudged, replay this much before it so the change is visible straight away. */
const B_PREVIEW_SEC = 1.5;
/** One frame. YouTube doesn't report the frame rate, so 30 fps, the common rate for tutorials. */
export const FRAME_SEC = 1 / 30;
/** Frame by frame "playing" moves one frame this often. */
export const FRAME_AUTO_MS = 1000;
export const DEFAULT_FRAME_STEP = 10;
/** Skipping back or forward (arrow keys, double tap) moves this far. */
export const SKIP_SEC = 5;

export interface Section {
  startSec: number;
  endSec?: number | null;
  /** Set for a saved loop: its use is recorded for the recent list. */
  loopId?: string;
}

/**
 * Player and loop state: the Android app's LoopController, step for step, so Revolution works
 * the same on the web. Looping runs on time updates: once time passes B it seeks to A.
 */
export class LoopController {
  player: Player | null = null;
  time = $state(0);
  duration = $state(0);
  playing = $state(false);
  rate = $state(1);

  step = $state<Step>('off');
  a = $state<number | null>(null);
  b = $state<number | null>(null);
  /** The saved loop being practised, if any. */
  savedLoopId = $state<string | null>(null);
  /** From settings: loops start at this speed once B is set; null asks each time. */
  defaultSpeed: Speed | null = null;
  /** From settings: how many frames the frame buttons move. */
  frameStep = $state(DEFAULT_FRAME_STEP);

  /** Frame by frame: the player stays paused and the app moves it a frame at a time. */
  frameMode = $state(false);
  frameAuto = $state(false);
  pickingSpeed = $state(false);

  private speedBefore: Speed | null = null;

  get isPlaying() { return this.frameMode ? this.frameAuto : this.playing; }
  get speed(): Speed { return this.frameMode ? FRAMES : speedOfRate(this.rate); }
  /** Looping is live from the speed step on, so nudges can be judged before picking a speed. */
  get looping() { return (this.step === 'speed' || this.step === 'looping') && this.a != null && this.b != null; }
  get canSetB() { return this.a != null && this.time >= this.a + MIN_LOOP_SEC; }

  onTime(t: number) {
    // Paused on a frame the time is ours: a late update mustn't undo a step.
    if (this.frameMode) return;
    this.time = t;
    if (this.looping && this.a != null && this.b != null && t >= this.b) this.player?.seekTo(this.a);
  }

  /** From the player's state changes. In frame mode the player must stay paused. */
  onPlaying(playing: boolean) {
    this.playing = playing;
    if (playing && this.frameMode) this.player?.pause();
  }

  togglePlay() { if (this.isPlaying) this.pause(); else this.play(); }
  play() { if (this.frameMode) this.frameAuto = true; else this.player?.play(); }
  pause() { if (this.frameMode) this.frameAuto = false; else this.player?.pause(); }

  /** Switches speed, keeping play or pause. */
  setSpeed(s: Speed) {
    if (s.rate == null) {
      if (this.frameMode) return;
      this.frameAuto = this.playing;
      this.frameMode = true;
      this.player?.pause();
    } else {
      this.rate = s.rate;
      this.player?.setPlaybackRate(s.rate);
      if (this.frameMode) {
        const resume = this.frameAuto;
        this.frameMode = false;
        this.frameAuto = false;
        if (resume) this.player?.play();
      }
    }
  }

  openSpeedPicker() { this.pickingSpeed = true; }

  /** Closing the picker without a choice; in the speed step that cancels Revolution. */
  closeSpeedPicker() {
    this.pickingSpeed = false;
    if (this.step === 'speed') this.stop();
  }

  pickSpeed(s: Speed) {
    if (this.step === 'speed') this.chooseSpeed(s);
    else { this.setSpeed(s); this.pickingSpeed = false; }
  }

  /** Steps frames forward or back; in a loop, leaving A–B wraps (to A going forward, B going back). */
  stepFrames(frames: number) {
    const next = this.time + frames * FRAME_SEC;
    let t: number;
    if (this.looping && this.a != null && this.b != null) {
      const outside = next > this.b + 0.001 || next < this.a - 0.001;
      t = !outside ? Math.min(Math.max(next, this.a), this.b) : frames > 0 ? this.a : this.b;
    } else {
      const last = this.duration > 0 ? this.duration : Number.MAX_VALUE;
      if (next >= last) this.frameAuto = false;
      t = Math.min(Math.max(next, 0), last);
    }
    this.seek(t);
  }

  frameButton(sign: number) { this.stepFrames(sign * this.frameStep); }

  skip(sec: number) {
    const last = this.duration > 0 ? this.duration : Number.MAX_VALUE;
    this.seek(Math.min(Math.max(this.time + sec, 0), last));
  }

  seek(t: number) { this.time = t; this.player?.seekTo(t); }

  private enter() { if (this.step === 'off') this.speedBefore = this.speed; }

  private leave() {
    this.step = 'off';
    const before = this.speedBefore;
    if (before && before.key !== this.speed.key) this.setSpeed(before);
    this.speedBefore = null;
  }

  start() {
    this.enter();
    this.a = null; this.b = null; this.savedLoopId = null;
    this.step = 'setA';
    this.play();
  }

  setA() { this.a = this.time; this.step = 'setB'; }

  setB() {
    if (!this.canSetB) return;
    this.b = this.time;
    this.toSpeedStep();
  }

  private toSpeedStep() {
    if (this.defaultSpeed) this.chooseSpeed(this.defaultSpeed);
    else {
      this.step = 'speed';
      this.pause();
      if (this.a != null) this.seek(this.a);
      this.pickingSpeed = true;
    }
  }

  chooseSpeed(s: Speed) {
    this.setSpeed(s);
    this.pickingSpeed = false;
    this.step = 'looping';
    this.replayFromA();
  }

  /** Loops a ready-made section (a chapter or saved loop): straight to choosing a speed. */
  loopSection(s: Section) {
    const end = s.endSec ?? (this.duration > s.startSec + MIN_LOOP_SEC ? this.duration : null);
    if (end == null) return;
    this.enter();
    this.savedLoopId = s.loopId ?? null;
    this.a = s.startSec;
    this.b = end;
    this.toSpeedStep();
  }

  /** Opens straight into looping a saved loop at [s]. */
  playSaved(s: Section, speed: Speed) {
    this.loopSection(s);
    if (this.step === 'speed' || this.step === 'looping') this.chooseSpeed(speed);
  }

  back() {
    this.pickingSpeed = false;
    switch (this.step) {
      case 'setB': this.a = null; this.step = 'setA'; break;
      case 'speed': this.b = null; this.play(); this.step = 'setB'; break;
      case 'looping': this.pause(); this.pickingSpeed = true; this.step = 'speed'; break;
      default: this.leave();
    }
  }

  /** Leaves Revolution; the video keeps playing normally. A and B are kept for Save. */
  stop() { this.pickingSpeed = false; this.leave(); }

  nudgeA(sign: number) {
    if (this.a == null) return;
    const max = (this.b ?? (this.duration > 0 ? this.duration : Number.MAX_VALUE)) - MIN_LOOP_SEC;
    this.a = Math.min(Math.max(this.a + sign * NUDGE_SEC, 0), max);
    if (this.step === 'speed') this.seek(this.a);
    else if (this.looping) this.replayFromA();
  }

  nudgeB(sign: number) {
    if (this.b == null) return;
    const min = (this.a ?? 0) + MIN_LOOP_SEC;
    const max = this.duration > 0 ? this.duration : Number.MAX_VALUE;
    const next = Math.min(Math.max(this.b + sign * NUDGE_SEC, min), max);
    this.b = next;
    if (this.step === 'speed') this.seek(next);
    else if (this.looping) this.seek(Math.max(this.a ?? 0, next - B_PREVIEW_SEC));
  }

  private replayFromA() {
    if (this.a == null) return;
    this.seek(this.a);
    this.play();
  }
}
