import { api } from './api';
import { StorageConnection, StorageProviderInfo } from '../types/models';

export const listProviders = () => api<StorageProviderInfo[]>('/storage/providers');
export const listConnections = () => api<StorageConnection[]>('/storage/connections');
export const startConnect = (provider: string, return_path: string) =>
  api<{ authorize_url: string }>(`/storage/oauth/${provider}/start`, { method: 'POST', body: { return_path } });
export const testConnection = (id: number) => api<{ ok: boolean }>(`/storage/connections/${id}/test`, { method: 'POST', body: {} });
export const disconnect = (id: number) => api<{ disconnected: boolean }>(`/storage/connections/${id}`, { method: 'DELETE' });
