import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '../hooks/useAuth';
import { Loading } from '../components/ui';

/** Landing page for platform single sign-on: /portal/sso#token=...&next=/events */
export default function SsoPage() {
  const { loginWithToken } = useAuth();
  const nav = useNavigate();
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const params = new URLSearchParams(window.location.hash.slice(1));
    const token = params.get('token');
    const next = params.get('next') ?? '/events';
    history.replaceState(null, '', window.location.pathname);
    if (!token) { setError('This sign-in link is missing its token.'); return; }
    loginWithToken(token)
      .then(() => nav(next.startsWith('/') ? next : '/events', { replace: true }))
      .catch(() => setError('This sign-in link has expired. Open it again from your platform.'));
  }, [loginWithToken, nav]);

  return error ? <p className="p-10 text-center text-danger">{error}</p> : <Loading label="Signing you in" />;
}
