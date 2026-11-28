// Thin fetch wrapper for the EventDrop REST API. Unwraps {success, data, error}.
export const API_BASE = `${import.meta.env.VITE_API_BASE_URL ?? ''}/api/rest/v1`;
const TOKEN_KEY = 'ed-token';

export class ApiError extends Error {
  constructor(message: string, public status: number, public code?: string) { super(message); }
}

export const getToken = (): string | null => {
  try { return localStorage.getItem(TOKEN_KEY); } catch { return null; }
};
export const setToken = (t: string | null) => {
  try { if (t) localStorage.setItem(TOKEN_KEY, t); else localStorage.removeItem(TOKEN_KEY); } catch { /* storage blocked */ }
};

let onUnauthorized: (() => void) | null = null;
export const setUnauthorizedHandler = (fn: () => void) => { onUnauthorized = fn; };

interface Options { method?: string; body?: unknown; guestToken?: string | null; auth?: boolean; }

export async function api<T>(path: string, opts: Options = {}): Promise<T> {
  const headers: Record<string, string> = {};
  if (opts.body !== undefined) headers['Content-Type'] = 'application/json';
  const token = opts.auth === false ? null : getToken();
  if (token) headers.Authorization = `Bearer ${token}`;
  if (opts.guestToken) headers['X-Guest-Token'] = opts.guestToken;

  let res: Response;
  try {
    res = await fetch(API_BASE + path, {
      method: opts.method ?? 'GET', headers,
      body: opts.body === undefined ? undefined : JSON.stringify(opts.body),
    });
  } catch {
    throw new ApiError('No connection. Check your internet and try again.', 0);
  }
  const text = await res.text();
  let json: { success?: boolean; data?: T; error?: string; code?: string } = {};
  try { json = text ? JSON.parse(text) : {}; } catch { /* non-JSON */ }
  if (!res.ok || json.success === false) {
    if (res.status === 401 && token && opts.auth !== false && onUnauthorized) onUnauthorized();
    throw new ApiError(json.error ?? `Request failed (${res.status})`, res.status, json.code);
  }
  return json.data as T;
}

/** Authenticated binary download (QR, PDFs) as an object URL. */
export async function apiBlobUrl(path: string): Promise<string> {
  const token = getToken();
  const res = await fetch(API_BASE + path, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
  if (!res.ok) throw new ApiError(`Download failed (${res.status})`, res.status);
  return URL.createObjectURL(await res.blob());
}

export function saveBlobUrl(url: string, filename: string) {
  const a = document.createElement('a');
  a.href = url; a.download = filename;
  document.body.appendChild(a); a.click(); a.remove();
}

export const qs = (params: Record<string, string | number | null | undefined>) => {
  const p = Object.entries(params).filter(([, v]) => v !== null && v !== undefined && v !== '');
  return p.length ? '?' + p.map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`).join('&') : '';
};
