import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { PageHeader } from '../components/Layout';
import { Button, Empty, ErrorNote, Loading, Pill, useToast } from '../components/ui';
import { disconnect, listConnections, listProviders, startConnect, testConnection } from '../services/storageService';
import { StorageConnection, StorageProviderInfo } from '../types/models';
import { dateOnly } from '../utils/format';

export default function StoragePage() {
  const toast = useToast();
  const [params, setParams] = useSearchParams();
  const [providers, setProviders] = useState<StorageProviderInfo[]>([]);
  const [conns, setConns] = useState<StorageConnection[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(params.get('error'));
  const [busy, setBusy] = useState<string | null>(null);

  const load = () => Promise.all([listProviders(), listConnections()])
    .then(([p, c]) => { setProviders(p); setConns(c); }).catch((e) => setError(e.message)).finally(() => setLoading(false));

  useEffect(() => {
    load();
    if (params.get('connected')) { toast('Cloud drive connected'); setParams({}, { replace: true }); }
  }, []); // eslint-disable-line

  const connect = async (code: string) => {
    setBusy(code);
    try { const r = await startConnect(code, '/storage'); window.location.href = r.authorize_url; }
    catch (e) { setError((e as Error).message); setBusy(null); }
  };

  if (loading) return <Loading />;
  const cloud = providers.filter((p) => p.code !== 'LOCAL');

  return (
    <>
      <PageHeader title="Cloud storage" sub="Every upload is kept on this server. Connect a drive to also get a copy in your own account, in a folder per event." />
      <ErrorNote message={error} />

      <h2 className="mb-3 mt-2 text-xl font-bold">Connect a drive</h2>
      <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        {cloud.map((p) => (
          <li key={p.code} className="flex flex-col rounded-lg border border-line bg-paper-raised p-4">
            <p className="font-display text-[17px] font-bold">{p.name}</p>
            <p className="mb-3 flex-1 text-[13.5px] text-ink-soft">
              {p.note ?? (p.enabled ? 'Sign in and allow EventDrop to add files.' : 'Not set up on this server yet. Ask your administrator to add it in conf.xml.')}
            </p>
            {p.code !== 'ICLOUD' && <Button variant={p.enabled ? 'primary' : 'secondary'} disabled={!p.enabled} busy={busy === p.code} onClick={() => connect(p.code)}>Connect</Button>}
          </li>
        ))}
      </ul>

      <h2 className="mb-3 mt-10 text-xl font-bold">Your connections</h2>
      {conns.length === 0 ? <Empty title="No drives connected">Uploads stay on this server until you connect one.</Empty> : (
        <ul className="divide-y divide-line rounded-lg border border-line bg-paper-raised">
          {conns.map((c) => (
            <li key={c.id} className="flex flex-wrap items-center gap-3 px-4 py-3">
              <div className="min-w-0 flex-1">
                <p className="font-semibold">{c.display_name} <span className="font-normal text-ink-soft">{c.account_label}</span></p>
                <p className="text-[13px] text-ink-soft">Connected {dateOnly(c.date_created)}. Used by {c.events_using} events, {c.synced_files} files copied.</p>
                {c.last_error && <p className="text-[13px] text-danger">Last problem: {c.last_error}</p>}
              </div>
              <Pill status={c.status} />
              <Button size="sm" busy={busy === `t${c.id}`} onClick={async () => {
                setBusy(`t${c.id}`);
                try { await testConnection(c.id); toast('Connection works'); load(); } catch (e) { toast((e as Error).message, 'error'); } finally { setBusy(null); }
              }}>Test</Button>
              {c.status === 'ACTIVE'
                ? <Button size="sm" variant="ghost" onClick={async () => { await disconnect(c.id); toast('Disconnected. New uploads stay on this server.'); load(); }}>Disconnect</Button>
                : <Button size="sm" onClick={() => connect(c.provider)}>Reconnect</Button>}
            </li>
          ))}
        </ul>
      )}
    </>
  );
}
