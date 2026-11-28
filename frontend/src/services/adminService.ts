import { api, qs } from './api';
import { ApiKey, Page, Plan, Tenant, User, WebhookDelivery } from '../types/models';

export const listUsers = (p: { q?: string; role?: string; status?: string; page?: number }) => api<Page<User>>('/users' + qs({ ...p, size: 50 }));
export const createUser = (body: Record<string, unknown>) => api<User>('/users', { method: 'POST', body });
export const updateUser = (id: number, body: Record<string, unknown>) => api<User>(`/users/${id}`, { method: 'PUT', body });
export const resetPassword = (id: number, password: string) => api<{ reset: boolean }>(`/users/${id}/reset-password`, { method: 'POST', body: { password } });

export const listPlans = () => api<Plan[]>('/plans');
export const savePlan = (id: number | null, body: Record<string, unknown>) =>
  api<Plan>(id ? `/admin/plans/${id}` : '/admin/plans', { method: id ? 'PUT' : 'POST', body });

export const listTenants = () => api<Tenant[]>('/admin/tenants');
export const saveTenant = (id: number | null, body: Record<string, unknown>) =>
  api<{ tenant: Tenant; webhook_secret?: string }>(id ? `/admin/tenants/${id}` : '/admin/tenants', { method: id ? 'PUT' : 'POST', body });
export const listApiKeys = (tenantId: number) => api<ApiKey[]>(`/admin/tenants/${tenantId}/api-keys`);
export const createApiKey = (tenantId: number, name: string) => api<ApiKey>(`/admin/tenants/${tenantId}/api-keys`, { method: 'POST', body: { name } });
export const revokeApiKey = (keyId: number) => api<{ revoked: boolean }>(`/admin/api-keys/${keyId}`, { method: 'DELETE' });
export const listDeliveries = (p: { tenant_id?: number; status?: string; page?: number }) => api<Page<WebhookDelivery>>('/webhooks/deliveries' + qs(p));
export const retryDelivery = (id: number) => api<{ queued: boolean }>(`/webhooks/deliveries/${id}/retry`, { method: 'POST', body: {} });

export interface SystemStats {
  hosts: number; expired_hosts: number; events: number; active_events: number; guests: number;
  media: number; storage_bytes: number; sync_failures: number; webhook_failures: number; tenants: number;
}
export const getStats = () => api<SystemStats>('/admin/stats');
