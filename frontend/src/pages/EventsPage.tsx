import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { PageHeader } from '../components/Layout';
import { Button, Empty, ErrorNote, Field, Loading, Modal, Pill, useToast } from '../components/ui';
import { createEvent, listEvents } from '../services/eventService';
import { EventSummary } from '../types/models';
import { EventStatus } from '../types/enums';
import { bytes, dateOnly, fromLocalInput } from '../utils/format';
import { useAuth } from '../hooks/useAuth';

const FILTERS: { label: string; value: string }[] = [
  { label: 'Current', value: '' }, { label: 'Drafts', value: EventStatus.DRAFT },
  { label: 'Closed', value: EventStatus.CLOSED }, { label: 'Archived', value: EventStatus.ARCHIVED },
];

export default function EventsPage() {
  const { user, isAdmin } = useAuth();
  const [events, setEvents] = useState<EventSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [status, setStatus] = useState('');
  const [q, setQ] = useState('');
  const [creating, setCreating] = useState(false);

  useEffect(() => {
    setEvents([]); setLoading(true); setError(null);
    const t = setTimeout(() => {
      listEvents({ status, q }).then((p) => setEvents(p.items)).catch((e) => setError(e.message)).finally(() => setLoading(false));
    }, q ? 250 : 0);
    return () => clearTimeout(t);
  }, [status, q]);

  const expired = user?.account_state === 'EXPIRED';

  return (
    <>
      <PageHeader title="Events" sub={isAdmin ? 'All events on this server' : 'Each event gets its own QR code and upload page.'}>
        <Button variant="primary" onClick={() => setCreating(true)} disabled={expired}>New event</Button>
      </PageHeader>

      <div className="mb-5 flex flex-wrap items-center gap-2">
        {FILTERS.map((f) => (
          <button key={f.value} type="button" onClick={() => setStatus(f.value)}
            className={`rounded-full px-3 py-1 text-[14px] ${status === f.value ? 'bg-ink text-white' : 'text-ink-soft hover:bg-paper-sunk'}`}>{f.label}</button>
        ))}
        <input className="input ml-auto max-w-xs" placeholder="Search by name, venue or code" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search events" />
      </div>

      <ErrorNote message={error} />
      {loading ? <Loading /> : events.length === 0 ? (
        <Empty title={q ? 'No events match that search' : 'No events yet'}
          action={!q && <Button variant="primary" onClick={() => setCreating(true)}>Create your first event</Button>}>
          {!q && 'Create an event to get a QR code guests can scan to send you their photos and videos.'}
        </Empty>
      ) : (
        <ul className="divide-y divide-line overflow-hidden rounded-lg border border-line bg-paper-raised">
          {events.map((e) => (
            <li key={e.id}>
              <Link to={`/events/${e.id}`} className="flex items-center gap-4 px-4 py-3 hover:bg-paper">
                <div className="h-14 w-14 shrink-0 overflow-hidden rounded-md" style={{ background: e.theme_color }}>
                  {e.cover_url && <img src={e.cover_url} alt="" className="h-full w-full object-cover" loading="lazy" />}
                </div>
                <div className="min-w-0 flex-1">
                  <p className="truncate font-display text-[17px] font-bold">{e.title}</p>
                  <p className="truncate text-[13.5px] text-ink-soft">
                    {[e.venue, dateOnly(e.starts_at), isAdmin ? e.owner_name : null].filter(Boolean).join(', ') || `Code ${e.event_code}`}
                  </p>
                </div>
                <div className="hidden text-right text-[13.5px] sm:block">
                  <p><b>{e.media_count}</b> uploads from <b>{e.guest_count}</b> guests</p>
                  <p className="text-ink-soft">{bytes(e.total_bytes)}</p>
                </div>
                <div className="flex w-28 flex-col items-end gap-1">
                  <Pill status={e.status} />
                  {e.pending_count > 0 && <span className="rounded bg-safelight px-1.5 py-0.5 text-[12px] font-bold text-ink">{e.pending_count} to review</span>}
                </div>
              </Link>
            </li>
          ))}
        </ul>
      )}
      <CreateEventModal open={creating} onClose={() => setCreating(false)} />
    </>
  );
}

function CreateEventModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const nav = useNavigate();
  const toast = useToast();
  const [title, setTitle] = useState('');
  const [venue, setVenue] = useState('');
  const [starts, setStarts] = useState('');
  const [preset, setPreset] = useState<'open' | 'private'>('open');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const submit = async () => {
    if (!title.trim()) { setError('Give the event a name'); return; }
    setBusy(true); setError(null);
    try {
      const settings = preset === 'open'
        ? { moderation_mode: 'AUTO_APPROVE', gallery_visibility: 'GUESTS', guest_identification_status: 'ACTIVE', guest_identification_fields: ['NAME'] }
        : { moderation_mode: 'MANUAL', gallery_visibility: 'HOST_ONLY', guest_identification_status: 'INACTIVE' };
      const ev = await createEvent({ title: title.trim(), venue: venue.trim() || null, starts_at: fromLocalInput(starts), settings });
      toast('Event created');
      nav(`/events/${ev.id}`);
    } catch (e) { setError((e as Error).message); }
    finally { setBusy(false); }
  };

  return (
    <Modal title="New event" open={open} onClose={onClose}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" busy={busy} onClick={submit}>Create event</Button></>}>
      <div className="space-y-4">
        <Field label="Event name"><input className="input" value={title} onChange={(e) => setTitle(e.target.value)} placeholder="Amani & Joy's wedding" /></Field>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Venue"><input className="input" value={venue} onChange={(e) => setVenue(e.target.value)} /></Field>
          <Field label="Starts"><input className="input" type="datetime-local" value={starts} onChange={(e) => setStarts(e.target.value)} /></Field>
        </div>
        <div>
          <p className="mb-1 text-[13px] font-semibold">How should it start?</p>
          <div className="grid gap-2 sm:grid-cols-2">
            {([['open', 'Shared album', 'Guests give their name, uploads appear straight away, and guests can see each other’s photos.'],
              ['private', 'Private collection', 'Anyone can upload without signing in. Only you see the uploads, and you approve each one.']] as const).map(([v, l, h]) => (
              <button key={v} type="button" onClick={() => setPreset(v)} aria-pressed={preset === v}
                className={`rounded-md border p-3 text-left ${preset === v ? 'border-teal bg-teal-tint' : 'border-line hover:border-ink-faint'}`}>
                <span className="block font-semibold">{l}</span><span className="block text-[13px] text-ink-soft">{h}</span>
              </button>
            ))}
          </div>
          <p className="mt-2 text-[13px] text-ink-soft">You can change every setting afterwards.</p>
        </div>
        <ErrorNote message={error} />
      </div>
    </Modal>
  );
}
