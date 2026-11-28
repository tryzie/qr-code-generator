import { ReactNode, createContext, useCallback, useContext, useEffect, useState } from 'react';
import { getToken, setToken, setUnauthorizedHandler } from '../services/api';
import { getMe, login as loginApi } from '../services/authService';
import { User } from '../types/models';
import { Role } from '../types/enums';

interface AuthState {
  user: User | null; loading: boolean; isAdmin: boolean;
  login: (email: string, password: string) => Promise<void>;
  loginWithToken: (token: string) => Promise<void>;
  logout: () => void; refresh: () => Promise<void>;
}

const Ctx = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(true);

  const logout = useCallback(() => { setToken(null); setUser(null); }, []);
  const refresh = useCallback(async () => {
    if (!getToken()) { setUser(null); return; }
    try { setUser(await getMe()); } catch { logout(); }
  }, [logout]);

  useEffect(() => {
    setUnauthorizedHandler(logout);
    refresh().finally(() => setLoading(false));
  }, [refresh, logout]);

  const login = async (email: string, password: string) => {
    const r = await loginApi(email, password);
    setToken(r.token);
    await refresh();
  };
  const loginWithToken = async (token: string) => { setToken(token); await refresh(); };

  return (
    <Ctx.Provider value={{ user, loading, isAdmin: user?.role === Role.ADMIN, login, loginWithToken, logout, refresh }}>
      {children}
    </Ctx.Provider>
  );
}

export const useAuth = () => {
  const c = useContext(Ctx);
  if (!c) throw new Error('useAuth outside AuthProvider');
  return c;
};
