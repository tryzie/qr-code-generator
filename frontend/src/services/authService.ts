import { api } from './api';
import { User } from '../types/models';

export const login = (email: string, password: string) =>
  api<{ token: string; expires_in: number; user: User }>('/auth/login', { method: 'POST', body: { email, password }, auth: false });
export const getMe = () => api<User>('/auth/me');
export const changePassword = (current_password: string, new_password: string) =>
  api<{ changed: boolean }>('/auth/change-password', { method: 'POST', body: { current_password, new_password } });
