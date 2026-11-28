import { useEffect, useState } from 'react';
import { PageHeader } from '../../components/Layout';
import { Button, Empty, ErrorNote, Field, Loading, Modal, Pill, copyText, useToast } from '../../components/ui';
import { createApiKey, listApiKeys, listDeliveries, listTenants, retryDelivery, revokeApiKey, saveTenant } from '../../services/adminService';
import { API_BASE } from '../../services/api';
import { ApiKey, Tenant, WebhookDelivery } from '../../types/models';
import { dateTime } from '../../utils/format';

const EVENTS = ['event.created', 'event.updated', 'event.status_changed', 'guest.joined', 'media.uploaded', 'media.approved', 'media.rejected', 'media.deleted', 'media.synced'];

export default function IntegrationsPage() {
  const [tenants, setTenants] = useState<Tenant[] | null>(null);
  const [selected, setSelected] = useState<number | null>(null);
  const [adding, setAdding] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const load = () => listTenants().then((t) => { setTenants(t); if (!selected && t.length) setSelected(t[0].id); }).catch((e) => setError(e.message));
  useEffect(() => { load(); }, []); // eslint-disable-line

  const tenant = tenants?.find((t) => t.id === selected) ?? null;
  return (
    <>
      <PageHeader title="Integrations" sub="Other platforms, such as an events or ticketing site, that create hosts and events through the API.">
        <Button variant="primary" onClick={() => setAdding(true)}>Add platform</Button>
      </PageHeader>
      <ErrorNote message={error} />
      {!tenants ? <Loading /> : tenants.length === 0 ? (
        <Empty title="No platforms connected" action={<Button variant="primary" onClick={() => setAdding(true)}>Add platform</Button>}>
          Add a platform to get an API key it can use to create events and receive webhooks.
        </Empty>
      ) : (
        <div className="grid gap-6 lg:grid-cols-[240px_1fr]">
          <ul className="space-y-1">
            {tenants.map((t) => (
              <li key={t.id}>
                <button type="button" onClick={() => setSelected(t.id)}
                  className={`w-full rounded-md px-3 py-2 text-left ${t.id === selected ? 'bg-ink text-white' : 'hover:bg-paper-sunk'}`}>
                  <span className="block font-medium">{t.name}</span>
                  <span className={`block text-[12.5px] ${t.id === selected ? 'text-white/70' : 'text-ink-soft'}`}>{t.users} hosts, {t.events} events</span>
                </button>
              </li>
            ))}
          </ul>
          {tenant && <TenantPanel key={tenant.id} tenant={tenant} onChanged={load} />}
        </div>
      )}
      {adding && <AddTenantModal onClose={() => setAdding(false)} onSaved={(id) => { setAdding(false); setSelected(id); load(); }} />}
    </>
  );
}

function SecretOnce({ label, value, onClose }: { label: string; value: string; onClose: () => void }) {
  const toast = useToast();
  return (
    <Modal open title={label} onClose={onClose} footer={<Button variant="primary" onClick={onClose}>I've saved it</Button>}>
      <p className="mb-3">Copy this now. It won't be shown again.</p>
      <div className="flex gap-2">
        <input readOnly className="input font-mono text-[13px]" value={value} onFocus={(e) => e.target.select()} aria-label={label} />
        <Button onClick={() => { copyText(value); toast('Copied'); }}>Copy</Button>
      </div>
    </Modal>
  );
}

function AddTenantModal({ onClose, onSaved }: { onClose: () => void; onSaved: (id: number) => void }) {
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [url, setUrl] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [secret, setSecret] = useState<{ id: number; value: string } | null>(null);
  if (secret) return <SecretOnce label="Webhook signing secret" value={secret.value} onClose={() => onSaved(secret.id)} />;
  return (
    <Modal open title="Add platform" onClose={onClose}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" busy={busy} onClick={async () => {
        setBusy(true); setError(null);
        try { const r = await saveTenant(null, { name, contact_email: email || null, webhook_url: url || null }); setSecret({ id: r.tenant.id, value: r.webhook_secret! }); }
        catch (e) { setError((e as Error).message); } finally { setBusy(false); }
      }}>Add platform</Button></>}>
      <div className="space-y-4">
        <Field label="Platform name"><input className="input" value={name} onChange={(e) => setName(e.target.value)} /></Field>
        <Field label="Technical contact email"><input className="input" value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
        <Field label="Webhook URL" hint="Optional. We POST here when guests upload, media is approved and so on."><input className="input" value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://platform.example.com/hooks/eventdrop" /></Field>
        <ErrorNote message={error} />
      </div>
    </Modal>
  );
}

function TenantPanel({ tenant, onChanged }: { tenant: Tenant; onChanged: () => void }) {
  const toast = useToast();
  const [keys, setKeys] = useState<ApiKey[]>([]);
  const [deliveries, setDeliveries] = useState<WebhookDelivery[]>([]);
  const [url, setUrl] = useState(tenant.webhook_url ?? '');
  const [events, setEvents] = useState<string[]>(tenant.webhook_events === '*' ? EVENTS : tenant.webhook_events.split(','));
  const [secret, setSecret] = useState<{ label: string; value: string } | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [keyName, setKeyName] = useState('');

  const load = () => {
    listApiKeys(tenant.id).then(setKeys).catch(() => {});
    listDeliveries({ tenant_id: tenant.id }).then((p) => setDeliveries(p.items)).catch(() => {});
  };
  useEffect(load, [tenant.id]); // eslint-disable-line

  const saveHook = async (rotate = false) => {
    setBusy(rotate ? 'rotate' : 'hook');
    try {
      const r = await saveTenant(tenant.id, { webhook_url: url || null, webhook_events: events.length === EVENTS.length ? '*' : events.join(','), rotate_webhook_secret: rotate });
      if (r.webhook_secret) setSecret({ label: 'New webhook signing secret', value: r.webhook_secret });
      toast('Webhook settings saved'); onChanged();
    } catch (e) { toast((e as Error).message, 'error'); } finally { setBusy(null); }
  };

  return (
    <div className="space-y-10">
      <section>
        <div className="flex flex-wrap items-center gap-3">
          <h2 className="text-2xl font-bold">{tenant.name}</h2><Pill status={tenant.status} />
          <Button size="sm" variant="ghost" className="ml-auto" onClick={async () => {
            await saveTenant(tenant.id, { status: tenant.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE' }); onChanged();
          }}>{tenant.status === 'ACTIVE' ? 'Suspend access' : 'Restore access'}</Button>
        </div>
        <p className="text-ink-soft">Code {tenant.code}{tenant.contact_email ? `, contact ${tenant.contact_email}` : ''}</p>
      </section>

      <section>
        <h3 className="mb-2 text-lg font-bold">API keys</h3>
        <p className="mb-3 text-[14px] text-ink-soft">Sent as the <code className="rounded bg-paper-sunk px-1">X-API-Key</code> header to <code className="rounded bg-paper-sunk px-1">{window.location.origin}{API_BASE}</code></p>
        <ul className="mb-3 divide-y divide-line rounded-lg border border-line bg-paper-raised">
          {keys.length === 0 && <li className="px-4 py-3 text-ink-soft">No keys yet.</li>}
          {keys.map((k) => (
            <li key={k.id} className="flex flex-wrap items-center gap-3 px-4 py-2.5 text-[14px]">
              <span className="font-medium">{k.name}</span><code className="text-ink-soft">{k.key_prefix}_…</code>
              <span className="text-ink-soft">{k.last_used_at ? `last used ${dateTime(k.last_used_at)}` : 'never used'}</span>
              <span className="ml-auto"><Pill status={k.status} /></span>
              {k.status === 'ACTIVE' && <Button size="sm" variant="ghost" onClick={async () => { await revokeApiKey(k.id); toast('Key revoked'); load(); onChanged(); }}>Revoke</Button>}
            </li>
          ))}
        </ul>
        <div className="flex max-w-md gap-2">
          <input className="input" placeholder="Key name, e.g. production" value={keyName} onChange={(e) => setKeyName(e.target.value)} aria-label="Key name" />
          <Button busy={busy === 'key'} onClick={async () => {
            setBusy('key');
            try { const k = await createApiKey(tenant.id, keyName || 'Default'); setSecret({ label: 'New API key', value: k.api_key! }); setKeyName(''); load(); onChanged(); }
            catch (e) { toast((e as Error).message, 'error'); } finally { setBusy(null); }
          }}>Create key</Button>
        </div>
      </section>

      <section className="space-y-3">
        <h3 className="text-lg font-bold">Webhooks</h3>
        <Field label="URL"><input className="input" value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://…" /></Field>
        <div className="flex flex-wrap gap-x-5 gap-y-1">
          {EVENTS.map((ev) => (
            <label key={ev} className="flex items-center gap-2 text-[14px]">
              <input type="checkbox" className="h-4 w-4 accent-[#0F6E68]" checked={events.includes(ev)} onChange={() => setEvents(events.includes(ev) ? events.filter((x) => x !== ev) : [...events, ev])} />
              <code>{ev}</code>
            </label>
          ))}
        </div>
        <div className="flex gap-2">
          <Button variant="primary" busy={busy === 'hook'} onClick={() => saveHook(false)}>Save webhooks</Button>
          <Button variant="ghost" busy={busy === 'rotate'} onClick={() => saveHook(true)}>New signing secret</Button>
        </div>
        <p className="text-[13px] text-ink-soft">Each request carries <code>X-EventDrop-Signature: t=…,v1=…</code>, an HMAC-SHA256 of <code>t + "." + body</code> using the signing secret.</p>

        <h4 className="pt-3 font-semibold">Recent deliveries</h4>
        {deliveries.length === 0 ? <p className="text-ink-soft">Nothing sent yet.</p> : (
          <div className="overflow-x-auto rounded-lg border border-line bg-paper-raised">
            <table className="w-full text-left text-[13.5px]">
              <tbody className="divide-y divide-line">
                {deliveries.map((d) => (
                  <tr key={d.id}>
                    <td className="px-3 py-2"><code>{d.event_type}</code></td>
                    <td className="px-3 py-2 text-ink-soft">{dateTime(d.date_created)}</td>
                    <td className="px-3 py-2"><Pill status={d.status} /> {d.response_code && <span className="text-ink-soft">HTTP {d.response_code}</span>}</td>
                    <td className="max-w-[260px] truncate px-3 py-2 text-danger" title={d.last_error ?? ''}>{d.status !== 'DELIVERED' ? d.last_error : ''}</td>
                    <td className="px-3 py-2 text-right">{d.status !== 'DELIVERED' && <Button size="sm" onClick={async () => { await retryDelivery(d.id); toast('Queued for retry'); load(); }}>Retry</Button>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
      {secret && <SecretOnce label={secret.label} value={secret.value} onClose={() => setSecret(null)} />}
    </div>
  );
}
