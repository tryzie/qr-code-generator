import { api, qs } from './api';
import { GuestSession, Media, Page, PublicEvent } from '../types/models';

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
export const gallery = (token: string, gt: string | null, page: number) =>
  api<Page<Media>>(`/public/events/${encodeURIComponent(token)}/gallery` + qs({ page, size: 40 }), { guestToken: gt, auth: false });
export const deleteMine = (token: string, gt: string, uid: string) =>
  api<{ deleted: boolean }>(`/public/events/${encodeURIComponent(token)}/media/${uid}`, { method: 'DELETE', guestToken: gt, auth: false });
