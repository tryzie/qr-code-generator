export const bytes = (n: number | null | undefined): string => {
  if (n === null || n === undefined) return '—';
  if (n < 1024) return `${n} B`;
  const u = ['KB', 'MB', 'GB', 'TB'];
  let v = n / 1024, i = 0;
  while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
  return `${v >= 10 ? Math.round(v) : v.toFixed(1)} ${u[i]}`;
};

export const dateTime = (iso: string | null | undefined): string => {
  if (!iso) return '—';
  return new Date(iso).toLocaleString(undefined, { day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
};

export const dateOnly = (iso: string | null | undefined): string => {
  if (!iso) return '';
  return new Date(iso).toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'long', year: 'numeric' });
};

export const duration = (sec: number | string | null | undefined): string => {
  if (sec === null || sec === undefined) return '';
  const s = Math.round(Number(sec));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
};

/** ISO (UTC) -> value for <input type="datetime-local"> in the viewer's local time. */
export const toLocalInput = (iso: string | null | undefined): string => {
  if (!iso) return '';
  const d = new Date(iso);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

/** <input type="datetime-local"> value (local time) -> ISO UTC, or null. */
export const fromLocalInput = (v: string): string | null => (v ? new Date(v).toISOString() : null);

export const MB = 1024 * 1024;
export const toMB = (b: number | null | undefined): string => (b === null || b === undefined ? '' : String(Math.round((b / MB) * 10) / 10));
export const fromMB = (v: string): number | null => (v.trim() === '' ? null : Math.round(parseFloat(v) * MB));
export const numOrNull = (v: string): number | null => (v.trim() === '' ? null : parseInt(v, 10));
