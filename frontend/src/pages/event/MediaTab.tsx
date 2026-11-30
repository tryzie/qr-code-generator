import { useCallback, useEffect, useState } from 'react';
import { Button, Empty, ErrorNote, Loading, Modal, Pill, useToast } from '../../components/ui';
import { Lightbox, MediaThumb } from '../../components/MediaViewer';
import { deleteMedia, hostFaceSearch, listMedia, listTags, moderate, retag, syncToDrive, zipLink } from '../../services/eventService';
import { toJpeg } from '../../services/publicService';
import { EventDetail, Media, TagCount } from '../../types/models';
import { ModerationStatus } from '../../types/enums';
import { bytes } from '../../utils/format';

const STATUS_FILTERS = [
  { label: 'All', value: '' }, { label: 'Waiting for review', value: 'PENDING' },
  { label: 'Approved', value: 'APPROVED' }, { label: 'Rejected', value: 'REJECTED' },
];
const TYPE_FILTERS = [{ label: 'Photos and videos', value: '' }, { label: 'Photos', value: 'IMAGE' }, { label: 'Videos', value: 'VIDEO' }];

export default function MediaTab({ ev, onChanged }: { ev: EventDetail; onChanged: () => void }) {
  const toast = useToast();
  const [items, setItems] = useState<Media[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [status, setStatus] = useState(ev.stats.pending > 0 ? 'PENDING' : '');
  const [type, setType] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [viewing, setViewing] = useState<number | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [zipOpen, setZipOpen] = useState(false);
  const [q, setQ] = useState('');
  const [query, setQuery] = useState('');
  const [tag, setTag] = useState('');
  const [tags, setTags] = useState<TagCount[]>([]);
  const [faceResults, setFaceResults] = useState<Media[] | null>(null);

  useEffect(() => { const t = setTimeout(() => setQuery(q.trim()), 300); return () => clearTimeout(t); }, [q]);
  useEffect(() => { if (ev.settings.ai_tagging_enabled) listTags(ev.id).then(setTags).catch(() => setTags([])); }, [ev.id, ev.settings.ai_tagging_enabled, ev.stats.media]);

  const load = useCallback(async (p: number, replace: boolean) => {
    setLoading(true); setError(null);
    try {
      const flagged = status === 'FLAGGED';
      const r = await listMedia(ev.id, {
        moderation_status: flagged ? '' : status, flagged: flagged ? 'true' : '', media_type: type, tag, q: query, page: p, size: 48,
      });
      setItems((cur) => (replace ? r.items : [...cur, ...r.items]));
      setTotal(r.total); setPage(p);
    } catch (e) { setError((e as Error).message); }
    finally { setLoading(false); }
  }, [ev.id, status, type, tag, query]);

  const findPerson = async (file: File | undefined) => {
    if (!file) return;
    setBusy('face');
    try {
      const r = await hostFaceSearch(ev.id, await toJpeg(file));
      setFaceResults(r.items);
      setSelected(new Set());
    } catch (e) { toast((e as Error).message, 'error'); }
    finally { setBusy(null); }
  };
  const shown = faceResults ?? items;

  useEffect(() => { setItems([]); setSelected(new Set()); load(1, true); }, [load]);

  const toggle = (uid: string) => setSelected((s) => { const n = new Set(s); if (n.has(uid)) n.delete(uid); else n.add(uid); return n; });

  const act = async (action: 'APPROVE' | 'REJECT', uids: string[]) => {
    setBusy(action);
    try {
      const r = await moderate(ev.id, action, uids);
      toast(`${r.updated} ${action === 'APPROVE' ? 'approved' : 'rejected'}`);
      setSelected(new Set()); load(1, true); onChanged();
    } catch (e) { toast((e as Error).message, 'error'); }
    finally { setBusy(null); }
  };

  const remove = async () => {
    setBusy('delete');
    try {
      const r = await deleteMedia(ev.id, [...selected]);
      toast(`${r.deleted} deleted`); setConfirmDelete(false); setSelected(new Set()); load(1, true); onChanged();
    } catch (e) { toast((e as Error).message, 'error'); }
    finally { setBusy(null); }
  };

  const downloadZip = async (which: string) => {
    setBusy('zip');
    try { const { url } = await zipLink(ev.id, which); window.location.href = url; setZipOpen(false); }
    catch (e) { toast((e as Error).message, 'error'); }
    finally { setBusy(null); }
  };

  const sel = [...selected];
  return (
    <>
      <div className="mb-4 flex flex-wrap items-center gap-2">
        {[...STATUS_FILTERS, ...(ev.settings.ai_tagging_enabled ? [{ label: 'Flagged by AI', value: 'FLAGGED' }] : [])].map((f) => (
          <button key={f.value} type="button" onClick={() => setStatus(f.value)}
            className={`rounded-full px-3 py-1 text-[14px] ${status === f.value ? 'bg-ink text-white' : 'text-ink-soft hover:bg-paper-sunk'}`}>
            {f.label}{f.value === 'PENDING' && ev.stats.pending > 0 ? ` (${ev.stats.pending})` : ''}
          </button>
        ))}
        <select className="input w-auto py-1" value={type} onChange={(e) => setType(e.target.value)} aria-label="Media type">
          {TYPE_FILTERS.map((f) => <option key={f.value} value={f.value}>{f.label}</option>)}
        </select>
        <div className="ml-auto flex gap-2">
          {ev.storage.provider !== 'LOCAL' && (
            <Button size="sm" busy={busy === 'sync'} onClick={async () => {
              setBusy('sync');
              try { const r = await syncToDrive(ev.id); toast(r.queued ? `${r.queued} files queued for ${ev.storage.display_name}` : 'Everything is already in your drive'); }
              catch (e) { toast((e as Error).message, 'error'); } finally { setBusy(null); }
            }}>Copy all to {ev.storage.display_name}</Button>
          )}
          <Button size="sm" onClick={() => setZipOpen(true)} disabled={ev.stats.media === 0}>Download all</Button>
        </div>
      </div>

      <div className="mb-4 flex flex-wrap items-center gap-2">
        <input className="input max-w-xs py-1.5" placeholder={ev.settings.ai_tagging_enabled ? 'Search tags, descriptions, captions, names' : 'Search captions, file names, names'}
          value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search uploads" />
        {ev.settings.face_search_enabled && (
          <label className={`inline-flex cursor-pointer items-center gap-2 rounded-md border border-line bg-paper-raised px-3 py-1.5 text-[13px] font-medium hover:border-ink-faint ${busy === 'face' ? 'opacity-60' : ''}`}>
            <input type="file" accept="image/*" className="sr-only" onChange={(e) => { findPerson(e.target.files?.[0]); e.target.value = ''; }} />
            {busy === 'face' ? 'Searching…' : 'Find a person by photo'}
          </label>
        )}
        {ev.settings.ai_tagging_enabled && (
          <button type="button" className="text-[13px] text-ink-soft underline underline-offset-2" onClick={async () => {
            try { const r = await retag(ev.id); toast(r.queued ? `${r.queued} uploads queued for tagging` : 'Everything is already tagged'); } catch (e) { toast((e as Error).message, 'error'); }
          }}>Tag untagged uploads</button>
        )}
      </div>
      {tags.length > 0 && !faceResults && (
        <div className="mb-4 flex flex-wrap gap-1.5" aria-label="Tags">
          {tags.slice(0, 18).map((t) => (
            <button key={t.tag} type="button" onClick={() => setTag(tag === t.tag ? '' : t.tag)} aria-pressed={tag === t.tag}
              className={`rounded-full border px-2.5 py-0.5 text-[13px] ${tag === t.tag ? 'border-ink bg-ink text-white' : 'border-line bg-paper-raised text-ink-soft hover:border-ink-faint'}`}>
              {t.tag} <span className={tag === t.tag ? 'text-white/60' : 'text-ink-faint'}>{t.count}</span>
            </button>
          ))}
        </div>
      )}
      {faceResults && (
        <div className="mb-4 flex items-center gap-3 rounded-md bg-teal-tint px-4 py-2.5 text-[14px] text-teal-dark">
          <span>{faceResults.length ? `${faceResults.length} uploads show this person, best match first.` : 'No uploads show this person.'}</span>
          <Button size="sm" className="ml-auto" onClick={() => setFaceResults(null)}>Back to all uploads</Button>
        </div>
      )}

      {sel.length > 0 && (
        <div className="sticky top-2 z-10 mb-4 flex flex-wrap items-center gap-2 rounded-lg bg-ink px-4 py-2.5 text-white shadow-lg">
          <span className="mr-auto text-[14px]">{sel.length} selected</span>
          <Button size="sm" variant="primary" busy={busy === 'APPROVE'} onClick={() => act('APPROVE', sel)}>Approve</Button>
          <Button size="sm" busy={busy === 'REJECT'} onClick={() => act('REJECT', sel)}>Reject</Button>
          <Button size="sm" variant="danger" onClick={() => setConfirmDelete(true)}>Delete</Button>
          <button type="button" className="text-[14px] text-white/70 underline" onClick={() => setSelected(new Set())}>Clear</button>
        </div>
      )}

      <ErrorNote message={error} />
      {ev.stats.pending > 0 && status !== 'APPROVED' && status !== 'REJECTED' && sel.length === 0 && (
        <div className="mb-4 flex flex-wrap items-center gap-3 rounded-md bg-safelight-tint px-4 py-2.5 text-[14px] text-safelight-ink">
          <span>Approved uploads appear in the guest gallery. Rejected ones stay hidden but are kept.</span>
          <Button size="sm" variant="primary" className="ml-auto" busy={busy === 'all'} onClick={async () => {
            setBusy('all');
            try { const r = await moderate(ev.id, 'APPROVE', [], true); toast(`${r.updated} approved`); load(1, true); onChanged(); }
            catch (e) { toast((e as Error).message, 'error'); } finally { setBusy(null); }
          }}>Approve all {ev.stats.pending}</Button>
        </div>
      )}

      {!loading && shown.length === 0 && !faceResults ? (
        <Empty title={status === 'PENDING' ? 'Nothing waiting for review' : 'No uploads yet'}>
          {status === 'PENDING' ? 'New uploads will show up here when the event asks you to approve them.' : 'Share the QR code from the Share tab and uploads will appear here.'}
        </Empty>
      ) : (
        <ul className="grid grid-cols-2 gap-3 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
          {shown.map((m, i) => (
            <li key={m.media_uid} className={`group relative overflow-hidden rounded-md border bg-paper-raised ${selected.has(m.media_uid) ? 'border-teal ring-2 ring-teal' : 'border-line'}`}>
              <button type="button" className="block w-full" onClick={() => setViewing(i)} aria-label={`View ${m.original_filename ?? 'upload'}`}>
                <MediaThumb m={m} className="aspect-square" />
              </button>
              <label className="absolute left-1.5 top-1.5 flex h-6 w-6 cursor-pointer items-center justify-center rounded bg-white/90 shadow">
                <input type="checkbox" checked={selected.has(m.media_uid)} onChange={() => toggle(m.media_uid)} aria-label="Select" className="h-4 w-4 accent-[#0F6E68]" />
              </label>
              <div className="space-y-1 px-2 py-1.5 text-[12.5px]">
                <div className="flex items-center justify-between gap-1">
                  <span className="truncate font-medium">{m.uploader_name || 'Anonymous'}</span>
                  {m.moderation_status !== ModerationStatus.APPROVED && <Pill status={m.moderation_status} />}
                </div>
                {m.ai_flagged && <p className="rounded bg-danger-tint px-1.5 py-0.5 text-danger" title={m.ai_flag_reason ?? ''}>Flagged: {m.ai_flag_reason || 'check this one'}</p>}
                {m.tags && m.tags.length > 0 && <p className="truncate text-ink-faint" title={m.tags.join(', ')}>{m.tags.slice(0, 3).join(', ')}</p>}
                <div className="flex items-center justify-between text-ink-soft">
                  <span>{bytes(m.size_bytes)}</span>
                  {m.sync_status && m.sync_status !== 'LOCAL' && <Pill status={m.sync_status} />}
                </div>
                {m.moderation_status === ModerationStatus.PENDING && (
                  <div className="flex gap-1 pt-0.5">
                    <Button size="sm" variant="primary" className="flex-1" onClick={() => act('APPROVE', [m.media_uid])}>Approve</Button>
                    <Button size="sm" className="flex-1" onClick={() => act('REJECT', [m.media_uid])}>Reject</Button>
                  </div>
                )}
              </div>
            </li>
          ))}
        </ul>
      )}
      {loading && <Loading />}
      {!loading && !faceResults && items.length < total && (
        <div className="mt-6 text-center"><Button onClick={() => load(page + 1, false)}>Show more ({total - items.length} left)</Button></div>
      )}

      {viewing !== null && (
        <Lightbox items={shown} index={viewing} onIndex={setViewing} onClose={() => setViewing(null)}
          actions={(m) => m.moderation_status !== ModerationStatus.APPROVED
            ? <button type="button" className="rounded-md bg-teal px-3 py-1.5" onClick={() => act('APPROVE', [m.media_uid])}>Approve</button>
            : <button type="button" className="rounded-md bg-white/10 px-3 py-1.5 hover:bg-white/20" onClick={() => act('REJECT', [m.media_uid])}>Hide from gallery</button>} />
      )}

      <Modal title={`Delete ${sel.length} uploads?`} open={confirmDelete} onClose={() => setConfirmDelete(false)}
        footer={<><Button onClick={() => setConfirmDelete(false)}>Cancel</Button><Button variant="danger" busy={busy === 'delete'} onClick={remove}>Delete {sel.length}</Button></>}>
        <p>The files are removed from this server{ev.storage.provider !== 'LOCAL' ? ` and from ${ev.storage.display_name}` : ''}. This can't be undone.</p>
      </Modal>

      <Modal title="Download uploads" open={zipOpen} onClose={() => setZipOpen(false)}>
        <p className="mb-3 text-ink-soft">You'll get a ZIP file with the original photos and videos and a spreadsheet listing who uploaded each one.</p>
        <div className="grid gap-2">
          <Button busy={busy === 'zip'} onClick={() => downloadZip('ALL')}>Everything ({ev.stats.media} files, {bytes(ev.stats.total_bytes)})</Button>
          <Button disabled={!ev.stats.approved} onClick={() => downloadZip('APPROVED')}>Approved only ({ev.stats.approved})</Button>
        </div>
      </Modal>
    </>
  );
}
