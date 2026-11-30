import { API_BASE, ApiError, api, qs } from './api';
import { GuestSession, Media, Page, PublicEvent, SlideshowFeed, TagCount } from '../types/models';

const guestKey = (token: string) => `ed-guest:${token}`;
export const loadGuestToken = (token: string): string | null => {
  try { return localStorage.getItem(guestKey(token)); } catch { return null; }
};
export const saveGuestToken = (token: string, gt: string | null) => {
  try { if (gt) localStorage.setItem(guestKey(token), gt); else localStorage.removeItem(guestKey(token)); } catch { /* ignore */ }
};

export type JoinResult =
  | { verification_required: true; guest_uid: string; channel: 'EMAIL' | 'SMS'; destination: string }
  | { verification_required: false; guest_token: string; guest: GuestSession };

export const getPublicEvent = (token: string, gt: string | null) =>
  api<PublicEvent>(`/public/events/${encodeURIComponent(token)}`, { guestToken: gt, auth: false });
export const joinEvent = (token: string, body: Record<string, string>) =>
  api<JoinResult>(`/public/events/${encodeURIComponent(token)}/join`, { method: 'POST', body, auth: false });
export const verifyCode = (token: string, guest_uid: string, code: string) =>
  api<JoinResult>(`/public/events/${encodeURIComponent(token)}/verify`, { method: 'POST', body: { guest_uid, code }, auth: false });
export const resendCode = (token: string, guest_uid: string) =>
  api<{ sent: boolean }>(`/public/events/${encodeURIComponent(token)}/resend-otp`, { method: 'POST', body: { guest_uid }, auth: false });
export const getMe = (token: string, gt: string) =>
  api<GuestSession>(`/public/events/${encodeURIComponent(token)}/me`, { guestToken: gt, auth: false });
export const myMedia = (token: string, gt: string) =>
  api<Media[]>(`/public/events/${encodeURIComponent(token)}/my-media`, { guestToken: gt, auth: false });
export const gallery = (token: string, gt: string | null, page: number, tag?: string | null) =>
  api<Page<Media>>(`/public/events/${encodeURIComponent(token)}/gallery` + qs({ page, size: 40, tag }), { guestToken: gt, auth: false });
export const galleryTags = (token: string, gt: string | null) =>
  api<TagCount[]>(`/public/events/${encodeURIComponent(token)}/tags`, { guestToken: gt, auth: false });

export const slideshowFeed = (slideshowToken: string, afterId?: number) =>
  api<SlideshowFeed>(`/public/slideshow/${encodeURIComponent(slideshowToken)}` + qs({ after_id: afterId }), { auth: false });

/** Guest selfie search. The image is sent once and not stored by the server. */
export async function findMe(token: string, gt: string | null, selfie: Blob): Promise<{ total: number; items: Media[] }> {
  const headers: Record<string, string> = { 'Content-Type': 'application/octet-stream' };
  if (gt) headers['X-Guest-Token'] = gt;
  const res = await fetch(`${API_BASE}/public/events/${encodeURIComponent(token)}/face-search?consent=true`, { method: 'POST', body: selfie, headers });
  const json = await res.json().catch(() => ({}));
  if (!res.ok || json.success === false) throw new ApiError(json.error ?? `Search failed (${res.status})`, res.status, json.code);
  return json.data;
}

/** Downscale any image the browser can decode (incl. iPhone HEIC in Safari) to a JPEG, max 1280px. */
export async function toJpeg(file: File, max = 1280): Promise<Blob> {
  const url = URL.createObjectURL(file);
  try {
    const img = await new Promise<HTMLImageElement>((resolve, reject) => {
      const i = new Image(); i.onload = () => resolve(i); i.onerror = () => reject(new Error('That photo could not be opened')); i.src = url;
    });
    const scale = Math.min(1, max / Math.max(img.naturalWidth, img.naturalHeight));
    const canvas = document.createElement('canvas');
    canvas.width = Math.round(img.naturalWidth * scale); canvas.height = Math.round(img.naturalHeight * scale);
    canvas.getContext('2d')!.drawImage(img, 0, 0, canvas.width, canvas.height);
    return await new Promise<Blob>((resolve, reject) => canvas.toBlob((b) => (b ? resolve(b) : reject(new Error('Could not prepare the photo'))), 'image/jpeg', 0.9));
  } finally {
    URL.revokeObjectURL(url);
  }
}
export const deleteMine = (token: string, gt: string, uid: string) =>
  api<{ deleted: boolean }>(`/public/events/${encodeURIComponent(token)}/media/${uid}`, { method: 'DELETE', guestToken: gt, auth: false });
