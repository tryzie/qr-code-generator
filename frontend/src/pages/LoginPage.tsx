import { useState } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../hooks/useAuth';
import { Button, ErrorNote, Field } from '../components/ui';
import { Logo } from '../components/Layout';

export default function LoginPage() {
  const { user, login } = useAuth();
  const nav = useNavigate();
  const loc = useLocation() as { state?: { from?: string } };
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (user) return <Navigate to={loc.state?.from ?? '/events'} replace />;

  const submit = async () => {
    if (!email.trim() || !password) { setError('Enter your email and password'); return; }
    setBusy(true); setError(null);
    try { await login(email.trim(), password); nav(loc.state?.from ?? '/events', { replace: true }); }
    catch (e) { setError((e as Error).message); }
    finally { setBusy(false); }
  };

  return (
    <div className="grid min-h-screen lg:grid-cols-[1.1fr_1fr]">
      <div className="hidden lg:flex flex-col justify-between bg-ink p-12 text-white">
        <Logo light />
        <div>
          <p className="font-display text-[44px] font-extrabold leading-[1.05]">Every guest's camera roll,<br />in one place.</p>
          <p className="mt-4 max-w-md text-white/70">Print a QR code, put it on the tables, and the photos and videos people take at your event come straight to you.</p>
        </div>
        <div className="filmstrip flex gap-1 rounded-sm" aria-hidden>
          {['#3B5BDB', '#F2A20C', '#0F6E68', '#C2255C', '#5F3DC4', '#2B8A3E'].map((c) => (
            <div key={c} className="h-16 flex-1" style={{ background: `linear-gradient(135deg, ${c}, #17162A)` }} />
          ))}
        </div>
      </div>
      <div className="flex items-center justify-center px-6 py-12">
        <div className="w-full max-w-sm" onKeyDown={(e) => e.key === 'Enter' && submit()}>
          <div className="lg:hidden mb-8"><Logo /></div>
          <h1 className="text-[30px] font-extrabold">Log in</h1>
          <p className="mb-6 text-ink-soft">Manage your events, QR codes and uploads.</p>
          <div className="space-y-4">
            <Field label="Email"><input className="input" type="email" autoComplete="username" value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
            <Field label="Password"><input className="input" type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} /></Field>
            <ErrorNote message={error} />
            <Button variant="primary" className="w-full" busy={busy} onClick={submit}>Log in</Button>
          </div>
        </div>
      </div>
    </div>
  );
}
