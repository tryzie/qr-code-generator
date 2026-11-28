import { useEffect, useState } from 'react';
import { PageHeader } from '../../components/Layout';
import { Button, Empty, ErrorNote, Field, Loading, Modal, Pill, useToast } from '../../components/ui';
import { createUser, getStats, listPlans, listUsers, resetPassword, SystemStats, updateUser } from '../../services/adminService';
import { Plan, User } from '../../types/models';
import { Role, UserStatus } from '../../types/enums';
import { bytes, dateOnly, fromLocalInput, toLocalInput } from '../../utils/format';
import { useAuth } from '../../hooks/useAuth';

export default function HostsPage() {
  const { isAdmin } = useAuth();
  const [users, setUsers] = useState<User[]>([]);
  const [plans, setPlans] = useState<Plan[]>([]);
  const [stats, setStats] = useState<SystemStats | null>(null);
  const [q, setQ] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [editing, setEditing] = useState<User | 'new' | null>(null);

  const load = () => listUsers({ q }).then((p) => setUsers(p.items)).catch((e) => setError(e.message)).finally(() => setLoading(false));
  useEffect(() => { const t = setTimeout(load, q ? 250 : 0); return () => clearTimeout(t); }, [q]); // eslint-disable-line
  useEffect(() => { listPlans().then(setPlans).catch(() => {}); getStats().then(setStats).catch(() => {}); }, []);

  if (!isAdmin) return <ErrorNote message="Admins only" />;
  return (
    <>
      <PageHeader title="Hosts" sub="People who can create events. Set an end date to give someone access for a limited time.">
        <Button variant="primary" onClick={() => setEditing('new')}>Add host</Button>
      </PageHeader>
      {stats && (
        <dl className="mb-6 grid grid-cols-2 gap-4 sm:grid-cols-5">
          {[['Hosts', stats.hosts], ['Expired', stats.expired_hosts], ['Active events', stats.active_events], ['Uploads', stats.media], ['Storage', bytes(stats.storage_bytes)]].map(([k, v]) => (
            <div key={k as string}><dt className="text-[13px] text-ink-soft">{k}</dt><dd className="font-display text-[24px] font-bold">{v}</dd></div>
          ))}
        </dl>
      )}
      <input className="input mb-4 max-w-sm" placeholder="Search name, email or reference" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search hosts" />
      <ErrorNote message={error} />
      {loading ? <Loading /> : users.length === 0 ? <Empty title="No hosts found" /> : (
        <div className="overflow-x-auto rounded-lg border border-line bg-paper-raised">
          <table className="w-full text-left text-[14px]">
            <thead className="border-b border-line text-[13px] text-ink-soft"><tr>
              <th className="px-4 py-2 font-medium">Name</th><th className="px-4 py-2 font-medium">Plan</th><th className="px-4 py-2 font-medium">Access until</th>
              <th className="px-4 py-2 font-medium">Status</th><th className="px-4 py-2 font-medium">Source</th><th />
            </tr></thead>
            <tbody className="divide-y divide-line">
              {users.map((u) => (
                <tr key={u.id}>
                  <td className="px-4 py-2.5"><p className="font-medium">{u.full_name} {u.role === Role.ADMIN && <span className="text-[12px] text-ink-soft">(admin)</span>}</p><p className="text-ink-soft">{u.email}</p></td>
                  <td className="px-4 py-2.5">{u.plan_name ?? '—'}</td>
                  <td className="px-4 py-2.5">{u.account_valid_until ? dateOnly(u.account_valid_until) : 'No end date'}</td>
                  <td className="px-4 py-2.5"><Pill status={u.account_state} /></td>
                  <td className="px-4 py-2.5 text-ink-soft">{u.tenant_name ?? 'Direct'}</td>
                  <td className="px-4 py-2.5 text-right"><Button size="sm" onClick={() => setEditing(u)}>Edit</Button></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {editing && <HostModal user={editing === 'new' ? null : editing} plans={plans} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); load(); }} />}
    </>
  );
}

function HostModal({ user, plans, onClose, onSaved }: { user: User | null; plans: Plan[]; onClose: () => void; onSaved: () => void }) {
  const toast = useToast();
  const [f, setF] = useState({
    full_name: user?.full_name ?? '', email: user?.email ?? '', phone_no: user?.phone_no ? `+${user.phone_no}` : '',
    password: '', role: user?.role ?? Role.HOST, status: user?.status ?? UserStatus.ACTIVE,
    plan_id: user?.plan_id ? String(user.plan_id) : String(plans.find((p) => p.code === 'FREE')?.id ?? ''),
    from: toLocalInput(user?.account_valid_from), until: toLocalInput(user?.account_valid_until),
  });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const quickUntil = (days: number) => {
    const d = new Date(); d.setDate(d.getDate() + days); d.setHours(23, 59, 0, 0);
    setF({ ...f, until: toLocalInput(d.toISOString()) });
  };

  const save = async () => {
    setBusy(true); setError(null);
    const body: Record<string, unknown> = {
      full_name: f.full_name, email: f.email, phone_no: f.phone_no || null, role: f.role, status: f.status,
      plan_id: f.plan_id ? Number(f.plan_id) : null, account_valid_from: fromLocalInput(f.from), account_valid_until: fromLocalInput(f.until),
    };
    try {
      if (user) {
        await updateUser(user.id, body);
        if (f.password) await resetPassword(user.id, f.password);
      } else {
        await createUser({ ...body, password: f.password });
      }
      toast(user ? 'Host updated' : 'Host added');
      onSaved();
    } catch (e) { setError((e as Error).message); }
    finally { setBusy(false); }
  };

  return (
    <Modal open title={user ? 'Edit host' : 'Add host'} onClose={onClose}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" busy={busy} onClick={save}>{user ? 'Save host' : 'Add host'}</Button></>}>
      <div className="space-y-4">
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Full name"><input className="input" value={f.full_name} onChange={(e) => setF({ ...f, full_name: e.target.value })} /></Field>
          <Field label="Email"><input className="input" type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></Field>
          <Field label="Phone"><input className="input" value={f.phone_no} onChange={(e) => setF({ ...f, phone_no: e.target.value })} placeholder="0712 345 678" /></Field>
          <Field label={user ? 'New password' : 'Password'} hint={user ? 'Leave empty to keep the current one.' : 'At least 8 characters. Share it with the host.'}>
            <input className="input" type="text" value={f.password} onChange={(e) => setF({ ...f, password: e.target.value })} />
          </Field>
          <Field label="Plan">
            <select className="input" value={f.plan_id} onChange={(e) => setF({ ...f, plan_id: e.target.value })}>
              <option value="">No plan limits</option>
              {plans.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
            </select>
          </Field>
          <Field label="Status">
            <select className="input" value={f.status} onChange={(e) => setF({ ...f, status: e.target.value as UserStatus })}>
              {Object.values(UserStatus).map((s) => <option key={s} value={s}>{s.charAt(0) + s.slice(1).toLowerCase()}</option>)}
            </select>
          </Field>
          <Field label="Access starts" hint="Empty: immediately."><input className="input" type="datetime-local" value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} /></Field>
          <Field label="Access ends" hint="After this the host can't log in and their events stop taking uploads.">
            <input className="input" type="datetime-local" value={f.until} onChange={(e) => setF({ ...f, until: e.target.value })} />
          </Field>
        </div>
        <div className="flex flex-wrap gap-2 text-[13px]">
          <span className="text-ink-soft">Access for</span>
          {[[7, '1 week'], [30, '30 days'], [90, '3 months'], [365, '1 year']].map(([d, l]) => (
            <button key={d} type="button" className="link" onClick={() => quickUntil(d as number)}>{l}</button>
          ))}
          <button type="button" className="link" onClick={() => setF({ ...f, until: '' })}>no end date</button>
        </div>
        <Field label="Role">
          <select className="input max-w-xs" value={f.role} onChange={(e) => setF({ ...f, role: e.target.value as Role })}>
            <option value={Role.HOST}>Host</option><option value={Role.ADMIN}>Administrator</option>
          </select>
        </Field>
        <ErrorNote message={error} />
      </div>
    </Modal>
  );
}
