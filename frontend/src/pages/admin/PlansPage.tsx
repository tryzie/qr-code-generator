import { useEffect, useState } from 'react';
import { PageHeader } from '../../components/Layout';
import { Button, ErrorNote, Field, Loading, Modal, Pill, Toggle, useToast } from '../../components/ui';
import { listPlans, savePlan } from '../../services/adminService';
import { Plan } from '../../types/models';
import { bytes, fromMB, numOrNull, toMB } from '../../utils/format';

export default function PlansPage() {
  const [plans, setPlans] = useState<Plan[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [editing, setEditing] = useState<Plan | 'new' | null>(null);
  const load = () => listPlans().then(setPlans).catch((e) => setError(e.message));
  useEffect(() => { load(); }, []);

  return (
    <>
      <PageHeader title="Plans" sub="Limits that apply to every event a host creates. Event settings can be stricter, never looser.">
        <Button variant="primary" onClick={() => setEditing('new')}>Add plan</Button>
      </PageHeader>
      <ErrorNote message={error} />
      {!plans ? <Loading /> : (
        <div className="overflow-x-auto rounded-lg border border-line bg-paper-raised">
          <table className="w-full text-left text-[14px]">
            <thead className="border-b border-line text-[13px] text-ink-soft"><tr>
              <th className="px-4 py-2 font-medium">Plan</th><th className="px-4 py-2 font-medium">Events</th><th className="px-4 py-2 font-medium">Storage</th>
              <th className="px-4 py-2 font-medium">Largest file</th><th className="px-4 py-2 font-medium">Guests per event</th><th className="px-4 py-2 font-medium">Includes</th><th className="px-4 py-2 font-medium">Hosts</th><th />
            </tr></thead>
            <tbody className="divide-y divide-line">
              {plans.map((p) => (
                <tr key={p.id}>
                  <td className="px-4 py-2.5"><span className="font-medium">{p.name}</span> {p.status !== 'ACTIVE' && <Pill status={p.status} />}<p className="text-[12.5px] text-ink-soft">{p.code}</p></td>
                  <td className="px-4 py-2.5">{p.max_events ?? 'Unlimited'}</td>
                  <td className="px-4 py-2.5">{p.max_storage_bytes ? bytes(p.max_storage_bytes) : 'Unlimited'}</td>
                  <td className="px-4 py-2.5">{p.max_file_size_bytes ? bytes(p.max_file_size_bytes) : 'Server limit'}</td>
                  <td className="px-4 py-2.5">{p.max_guests_per_event ?? 'Unlimited'}</td>
                  <td className="px-4 py-2.5 text-ink-soft">{[p.allow_video && 'Videos', p.allow_cloud_storage && 'Cloud drives'].filter(Boolean).join(', ') || 'Photos only'}</td>
                  <td className="px-4 py-2.5">{p.users}</td>
                  <td className="px-4 py-2.5 text-right"><Button size="sm" onClick={() => setEditing(p)}>Edit</Button></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {editing && <PlanModal plan={editing === 'new' ? null : editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); load(); }} />}
    </>
  );
}

function PlanModal({ plan, onClose, onSaved }: { plan: Plan | null; onClose: () => void; onSaved: () => void }) {
  const toast = useToast();
  const [f, setF] = useState({
    code: plan?.code ?? '', name: plan?.name ?? '', description: plan?.description ?? '',
    max_events: String(plan?.max_events ?? ''), storage_gb: plan?.max_storage_bytes ? String(plan.max_storage_bytes / 1024 ** 3) : '',
    file_mb: toMB(plan?.max_file_size_bytes), guests: String(plan?.max_guests_per_event ?? ''),
    allow_video: plan?.allow_video ?? true, allow_cloud_storage: plan?.allow_cloud_storage ?? true, active: (plan?.status ?? 'ACTIVE') === 'ACTIVE',
  });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const save = async () => {
    setBusy(true); setError(null);
    try {
      await savePlan(plan?.id ?? null, {
        code: f.code, name: f.name, description: f.description || null, max_events: numOrNull(f.max_events),
        max_storage_bytes: f.storage_gb ? Math.round(parseFloat(f.storage_gb) * 1024 ** 3) : null, max_file_size_bytes: fromMB(f.file_mb),
        max_guests_per_event: numOrNull(f.guests), allow_video: f.allow_video, allow_cloud_storage: f.allow_cloud_storage, status: f.active ? 'ACTIVE' : 'INACTIVE',
      });
      toast('Plan saved'); onSaved();
    } catch (e) { setError((e as Error).message); } finally { setBusy(false); }
  };
  const n = (k: keyof typeof f, label: string, unit?: string) => (
    <Field label={label}><div className="flex items-center gap-2"><input className="input" placeholder="Unlimited" value={f[k] as string} onChange={(e) => setF({ ...f, [k]: e.target.value.replace(/[^0-9.]/g, '') })} />{unit && <span className="text-ink-soft">{unit}</span>}</div></Field>
  );
  return (
    <Modal open title={plan ? `Edit ${plan.name}` : 'Add plan'} onClose={onClose}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" busy={busy} onClick={save}>Save plan</Button></>}>
      <div className="space-y-4">
        <div className="grid gap-4 sm:grid-cols-2">
          {!plan && <Field label="Code" hint="Used by integrations, e.g. GOLD."><input className="input" value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} /></Field>}
          <Field label="Name"><input className="input" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field>
          {n('max_events', 'Events')}{n('storage_gb', 'Storage', 'GB')}{n('file_mb', 'Largest file', 'MB')}{n('guests', 'Guests per event')}
        </div>
        <Toggle checked={f.allow_video} onChange={(v) => setF({ ...f, allow_video: v })} label="Videos" />
        <Toggle checked={f.allow_cloud_storage} onChange={(v) => setF({ ...f, allow_cloud_storage: v })} label="Copies to Google Drive, OneDrive or Dropbox" />
        <Toggle checked={f.active} onChange={(v) => setF({ ...f, active: v })} label="Available for new hosts" />
        <ErrorNote message={error} />
      </div>
    </Modal>
  );
}
