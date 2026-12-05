/**
 * The speeds offered, slowest first (the app's Speed). Keys are what the app stores in loops and
 * settings, so a loop saved on the phone restarts at the same speed here: a YouTube rate's name
 * from the Android player library, or FRAMES.
 */
export interface Speed {
  key: string;
  label: string;
  /** Null for frame by frame, which the app does itself with the player paused. */
  rate: number | null;
}

export const SPEEDS: Speed[] = [
  { key: 'FRAMES', label: 'Frame by frame', rate: null },
  { key: 'RATE_0_25', label: '0.25×', rate: 0.25 },
  { key: 'RATE_0_5', label: '0.5×', rate: 0.5 },
  { key: 'RATE_0_75', label: '0.75×', rate: 0.75 },
  { key: 'RATE_1', label: '1×', rate: 1 },
];

export const FRAMES = SPEEDS[0];
export const NORMAL = SPEEDS[4];
export const speedOf = (key: string | null | undefined): Speed | null => SPEEDS.find((s) => s.key === key) ?? null;
export const speedOfRate = (rate: number): Speed => SPEEDS.find((s) => s.rate === rate) ?? NORMAL;
