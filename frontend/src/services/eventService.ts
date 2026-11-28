import { api, qs } from './api';
import { EventDetail, EventSettings, EventStats, EventSummary, Guest, Media, Page } from '../types/models';

export const listEvents = (p: { status?: string; q?: string; page?: number; user_id?: number }) =>
  api<Page<EventSummary>>('/events' + qs({ ...p, size: 50 }));
export const createEvent = (body: Record<string, unknown>) => api<EventDetail>('/events', { method: 'POST', body });
export const getEvent = (id: number) => api<EventDetail>(`/events/${id}`);
export const updateEvent = (id: number, body: Record<string, unknown>) => api<EventDetail>(`/events/${id}`, { method: 'PUT', body });
export const updateSettings = (id: number, body: Partial<EventSettings> & { access_pin?: string | null }) =>
  api<EventDetail>(`/events/${id}/settings`, { method: 'PUT', body });
export const setEventStatus = (id: number, status: string) => api<EventDetail>(`/events/${id}/status`, { method: 'POST', body: { status } });
export const rotateLink = (id: number) => api<EventDetail>(`/events/${id}/rotate-token`, { method: 'POST', body: {} });
export const deleteEvent = (id: number) => api<{ deleted: boolean }>(`/events/${id}`, { method: 'DELETE' });
export const getStats = (id: number) => api<EventStats>(`/events/${id}/stats`);

export const listMedia = (id: number, p: { moderation_status?: string; media_type?: string; sync_status?: string; page?: number; size?: number }) =>
  api<Page<Media>>(`/events/${id}/media` + qs(p));
export const moderate = (id: number, action: 'APPROVE' | 'REJECT' | 'RESET', media_uids: string[], all_pending = false) =>
  api<{ updated: number }>(`/events/${id}/media/moderate`, { method: 'POST', body: { action, media_uids, all_pending } });
export const deleteMedia = (id: number, media_uids: string[]) =>
  api<{ deleted: number }>(`/events/${id}/media/delete`, { method: 'POST', body: { media_uids } });
export const zipLink = (id: number, moderation_status: string) =>
  api<{ url: string }>(`/events/${id}/media/download-link`, { method: 'POST', body: { moderation_status } });
export const syncToDrive = (id: number) => api<{ queued: number }>(`/events/${id}/storage/sync`, { method: 'POST', body: {} });

export const listGuests = (id: number, q?: string, page = 1) => api<Page<Guest>>(`/events/${id}/guests` + qs({ q, page }));
export const blockGuest = (id: number, guestId: number, blocked: boolean) =>
  api<{ status: string }>(`/events/${id}/guests/${guestId}/block`, { method: 'POST', body: { blocked } });
