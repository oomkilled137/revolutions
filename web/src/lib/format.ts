/** 1:05.3, as the app shows loop times (Revolution.kt fmt). */
export function fmt(s: number): string {
  const t = Math.floor(s);
  const tenths = Math.floor((s - t) * 10);
  return `${Math.floor(t / 60)}:${String(t % 60).padStart(2, '0')}.${tenths}`;
}

/** 1:05.33, for frame by frame, where a step is about 0.03 s (fmtFine). */
export function fmtFine(s: number): string {
  const cs = Math.floor(s * 100);
  return `${Math.floor(cs / 6000)}:${String(Math.floor(cs / 100) % 60).padStart(2, '0')}.${String(cs % 100).padStart(2, '0')}`;
}

/** 1:05 or 1:02:05, for durations and chapter starts. */
export function clock(s: number): string {
  const t = Math.floor(s);
  const h = Math.floor(t / 3600);
  const m = Math.floor(t / 60) % 60;
  const sec = String(t % 60).padStart(2, '0');
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${sec}` : `${m}:${sec}`;
}

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' });
const timeFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

export function date(iso: string | null | undefined): string {
  return iso ? dateFormat.format(new Date(iso)) : '';
}

export function dateTime(iso: string | number | null | undefined): string {
  return iso == null ? '' : timeFormat.format(new Date(iso));
}

/** "just now", "5 minutes ago", "yesterday"…, for the offline banner and the history. */
export function ago(iso: string | number, now = Date.now()): string {
  const sec = Math.max(0, (now - new Date(iso).getTime()) / 1000);
  if (sec < 60) return 'just now';
  const rtf = new Intl.RelativeTimeFormat(undefined, { numeric: 'auto' });
  if (sec < 3600) return rtf.format(-Math.floor(sec / 60), 'minute');
  if (sec < 86400) return rtf.format(-Math.floor(sec / 3600), 'hour');
  if (sec < 7 * 86400) return rtf.format(-Math.floor(sec / 86400), 'day');
  return date(new Date(iso).toISOString());
}

export const count = (n: number) => n.toLocaleString();
export const plural = (n: number, one: string, many = one + 's') => `${count(n)} ${n === 1 ? one : many}`;
