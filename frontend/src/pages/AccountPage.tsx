import { useState } from 'react';
import { PageHeader } from '../components/Layout';
import { Button, ErrorNote, Field, Pill, useToast } from '../components/ui';
import { useAuth } from '../hooks/useAuth';
import { changePassword } from '../services/authService';
import { bytes, dateOnly } from '../utils/format';

export default function AccountPage() {
  const { user } = useAuth();
  const toast = useToast();
  const [cur, setCur] = useState('');
  const [next, setNext] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  if (!user) return null;
  const plan = user.plan;

  const meter = (used: number, max: number | null | undefined, fmt: (n: number) => string) => (
    <div>
      <div className="flex justify-between text-[14px]"><span>{fmt(used)}</span><span className="text-ink-soft">{max ? `of ${fmt(max)}` : 'no limit'}</span></div>
      {max ? <div className="mt-1 h-2 overflow-hidden rounded-full bg-paper-sunk"><div className={`h-full ${used / max > 0.9 ? 'bg-danger' : 'bg-teal'}`} style={{ width: `${Math.min(100, (used / max) * 100)}%` }} /></div> : null}
    </div>
  );

  return (
    <>
      <PageHeader title="Account" />
      <div className="grid gap-10 lg:grid-cols-2">
        <section className="space-y-4">
          <div><h2 className="text-xl font-bold">{user.full_name}</h2><p className="text-ink-soft">{user.email}</p></div>
          <dl className="grid grid-cols-2 gap-y-3 text-[14px]">
            <dt className="text-ink-soft">Status</dt><dd><Pill status={user.account_state} /></dd>
            <dt className="text-ink-soft">Active from</dt><dd>{user.account_valid_from ? dateOnly(user.account_valid_from) : 'Always'}</dd>
            <dt className="text-ink-soft">Active until</dt><dd>{user.account_valid_until ? dateOnly(user.account_valid_until) : 'No end date'}</dd>
            <dt className="text-ink-soft">Plan</dt><dd>{plan?.name ?? 'No plan limits'}</dd>
          </dl>
          {plan && user.usage && (
            <div className="space-y-4 rounded-lg border border-line bg-paper-raised p-4">
              <div><p className="mb-1 text-[13px] font-semibold">Events</p>{meter(user.usage.events, plan.max_events, String)}</div>
              <div><p className="mb-1 text-[13px] font-semibold">Storage</p>{meter(user.usage.storage_bytes, plan.max_storage_bytes, bytes)}</div>
              <p className="text-[13px] text-ink-soft">
                Largest file {plan.max_file_size_bytes ? bytes(plan.max_file_size_bytes) : 'set by the server'}. {plan.allow_video ? 'Videos allowed.' : 'Photos only.'} {plan.allow_cloud_storage ? 'Cloud drive copies included.' : ''}
              </p>
            </div>
          )}
        </section>
        <section className="space-y-4" onKeyDown={(e) => e.key === 'Enter' && document.getElementById('pw-save')?.click()}>
          <h2 className="text-xl font-bold">Change password</h2>
          <Field label="Current password"><input className="input" type="password" autoComplete="current-password" value={cur} onChange={(e) => setCur(e.target.value)} /></Field>
          <Field label="New password" hint="At least 8 characters."><input className="input" type="password" autoComplete="new-password" value={next} onChange={(e) => setNext(e.target.value)} /></Field>
          <ErrorNote message={error} />
          <Button id="pw-save" variant="primary" busy={busy} onClick={async () => {
            setBusy(true); setError(null);
            try { await changePassword(cur, next); setCur(''); setNext(''); toast('Password changed'); }
            catch (e) { setError((e as Error).message); } finally { setBusy(false); }
          }}>Change password</Button>
        </section>
      </div>
    </>
  );
}
