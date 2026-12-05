import { describe, expect, it } from 'vitest';
import { FRAME_SEC, LoopController, type Player } from './loop.svelte';
import { FRAMES, NORMAL, SPEEDS, speedOf } from './speed';

class FakePlayer implements Player {
  calls: string[] = [];
  play() { this.calls.push('play'); }
  pause() { this.calls.push('pause'); }
  seekTo(t: number) { this.calls.push(`seek ${t.toFixed(3)}`); }
  setPlaybackRate(r: number) { this.calls.push(`rate ${r}`); }
}

function setup() {
  const c = new LoopController();
  const p = new FakePlayer();
  c.player = p;
  c.duration = 120;
  return { c, p };
}

describe('Revolution', () => {
  it('sets A and B, asks for a speed, then loops back to A after B', () => {
    const { c, p } = setup();
    c.start();
    expect(c.step).toBe('setA');
    c.onTime(10); c.setA();
    c.onTime(10.1);
    expect(c.canSetB).toBe(false);
    c.onTime(14); c.setB();
    expect(c.step).toBe('speed');
    expect(c.pickingSpeed).toBe(true);
    c.pickSpeed(speedOf('RATE_0_5')!);
    expect(c.step).toBe('looping');
    expect(c.rate).toBe(0.5);
    p.calls = [];
    c.onTime(13.9);
    expect(p.calls).toEqual([]);
    c.onTime(14.05);
    expect(p.calls).toEqual(['seek 10.000']);
  });

  it('starts at the default speed without asking, and Stop puts the old speed back', () => {
    const { c } = setup();
    c.defaultSpeed = speedOf('RATE_0_75');
    c.start(); c.onTime(5); c.setA(); c.onTime(8); c.setB();
    expect(c.step).toBe('looping');
    expect(c.rate).toBe(0.75);
    c.stop();
    expect(c.step).toBe('off');
    expect(c.rate).toBe(1);
    expect([c.a, c.b]).toEqual([5, 8]);
  });

  it('closing the picker in the speed step cancels', () => {
    const { c } = setup();
    c.start(); c.onTime(5); c.setA(); c.onTime(8); c.setB();
    c.closeSpeedPicker();
    expect(c.step).toBe('off');
  });

  it('back walks the steps backwards', () => {
    const { c } = setup();
    c.defaultSpeed = NORMAL;
    c.start(); c.onTime(5); c.setA(); c.onTime(8); c.setB();
    c.back();
    expect(c.step).toBe('speed');
    c.back();
    expect([c.step, c.b]).toEqual(['setB', null]);
    c.back();
    expect([c.step, c.a]).toEqual(['setA', null]);
    c.back();
    expect(c.step).toBe('off');
  });

  it('nudges keep a minimum loop and stay inside the video', () => {
    const { c } = setup();
    c.loopSection({ startSec: 10, endSec: 10.5 });
    c.pickSpeed(NORMAL);
    c.nudgeA(1);
    expect(c.a).toBeCloseTo(10.2);
    c.nudgeB(-1);
    expect(c.b).toBeCloseTo(10.5);
    c.loopSection({ startSec: 0.2, endSec: 119.8 });
    c.nudgeA(-1); c.nudgeB(1);
    expect([c.a, c.b]).toEqual([0, 120]);
  });

  it('a chapter without an end loops to the end of the video', () => {
    const { c } = setup();
    c.defaultSpeed = NORMAL;
    c.loopSection({ startSec: 100, endSec: null, loopId: 'x' });
    expect([c.a, c.b, c.savedLoopId]).toEqual([100, 120, 'x']);
  });
});

describe('frame by frame', () => {
  it('keeps the player paused and steps itself, wrapping inside a loop', () => {
    const { c, p } = setup();
    c.loopSection({ startSec: 10, endSec: 11 });
    c.pickSpeed(FRAMES);
    expect(c.frameMode).toBe(true);
    c.onPlaying(true);
    expect(p.calls.at(-1)).toBe('pause');
    c.seek(10.98);
    c.stepFrames(1);
    expect(c.time).toBe(10);
    c.stepFrames(-1);
    expect(c.time).toBe(11);
    c.frameStep = 5;
    c.seek(10.5);
    c.frameButton(1);
    expect(c.time).toBeCloseTo(10.5 + 5 * FRAME_SEC);
  });

  it('leaving frame mode resumes playing if it was stepping', () => {
    const { c, p } = setup();
    c.setSpeed(FRAMES);
    c.play();
    expect(c.isPlaying).toBe(true);
    p.calls = [];
    c.setSpeed(SPEEDS[2]);
    expect(p.calls).toEqual(['rate 0.5', 'play']);
  });
});
