// Resumable chunked uploader. Chunks go up 3 at a time with retries; an interrupted upload resumes
// from the chunks the server already has (the upload id is remembered per file in localStorage).
import { API_BASE, ApiError, api } from './api';
import { Media } from '../types/models';

const PARALLEL = 3;
const RETRIES = 4;

interface InitResult { upload_uid: string; chunk_size: number; total_chunks: number }

const resumeKey = (token: string, f: File) => `ed-up:${token}:${f.name}:${f.size}:${f.lastModified}`;
const store = {
  get: (k: string) => { try { return localStorage.getItem(k); } catch { return null; } },
  set: (k: string, v: string) => { try { localStorage.setItem(k, v); } catch { /* ignore */ } },
  del: (k: string) => { try { localStorage.removeItem(k); } catch { /* ignore */ } },
};

function putChunk(uid: string, index: number, blob: Blob, gt: string, onBytes: (n: number) => void, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('PUT', `${API_BASE}/public/uploads/${uid}/chunks/${index}`);
    xhr.setRequestHeader('X-Guest-Token', gt);
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    let last = 0;
    xhr.upload.onprogress = (e) => { onBytes(e.loaded - last); last = e.loaded; };
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) { onBytes(blob.size - last); resolve(); return; }
      let msg = `Upload failed (${xhr.status})`;
      try { msg = JSON.parse(xhr.responseText).error ?? msg; } catch { /* ignore */ }
      onBytes(-last);
      reject(new ApiError(msg, xhr.status));
    };
    xhr.onerror = () => { onBytes(-last); reject(new ApiError('Connection lost', 0)); };
    xhr.onabort = () => { onBytes(-last); reject(new ApiError('Cancelled', -1)); };
    signal.addEventListener('abort', () => xhr.abort(), { once: true });
    xhr.send(blob);
  });
}

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

export async function uploadFile(opts: {
  eventToken: string; guestToken: string; file: File; caption?: string;
  onProgress: (fraction: number) => void; signal: AbortSignal;
}): Promise<Media> {
  const { eventToken, guestToken: gt, file, signal } = opts;
  const key = resumeKey(eventToken, file);
  let init: InitResult | null = null;
  let have = new Set<number>();

  const saved = store.get(key);
  if (saved) {
    try {
      const st = await api<InitResult & { status: string; received_chunks: number[] }>(`/public/uploads/${saved}`, { guestToken: gt, auth: false });
      if (st.status === 'INITIATED') { init = { ...st, upload_uid: saved }; have = new Set(st.received_chunks); }
    } catch { /* start fresh */ }
  }
  if (!init) {
    init = await api<InitResult>(`/public/events/${encodeURIComponent(eventToken)}/uploads`, {
      method: 'POST', guestToken: gt, auth: false,
      body: { filename: file.name, size: file.size, mime_type: file.type || null, caption: opts.caption || null },
    });
    store.set(key, init.upload_uid);
  }

  const { upload_uid, chunk_size, total_chunks } = init;
  let sent = [...have].reduce((sum, i) => sum + Math.min(chunk_size, file.size - i * chunk_size), 0);
  const report = () => opts.onProgress(Math.min(0.99, sent / file.size));
  report();

  const queue = Array.from({ length: total_chunks }, (_, i) => i).filter((i) => !have.has(i));
  const worker = async () => {
    while (queue.length) {
      const i = queue.shift()!;
      const blob = file.slice(i * chunk_size, Math.min(file.size, (i + 1) * chunk_size));
      for (let attempt = 0; ; attempt++) {
        if (signal.aborted) throw new ApiError('Cancelled', -1);
        try {
          await putChunk(upload_uid, i, blob, gt, (n) => { sent += n; report(); }, signal);
          break;
        } catch (e) {
          const err = e as ApiError;
          const retryable = err.status === 0 || err.status >= 500 || err.status === 429;
          if (!retryable || attempt >= RETRIES) throw err;
          await sleep(800 * 2 ** attempt);
        }
      }
    }
  };
  await Promise.all(Array.from({ length: Math.min(PARALLEL, Math.max(1, queue.length)) }, worker));

  try {
    const media = await api<Media>(`/public/uploads/${upload_uid}/complete`, { method: 'POST', guestToken: gt, auth: false });
    opts.onProgress(1);
    return media;
  } finally {
    store.del(key);
  }
}
