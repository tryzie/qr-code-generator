import { useCallback, useEffect, useState } from 'react';
import { Link, NavLink, Route, Routes, useLocation, useParams } from 'react-router-dom';
import { ErrorNote, Loading, Pill } from '../components/ui';
import { getEvent } from '../services/eventService';
import { EventDetail } from '../types/models';
import { dateOnly } from '../utils/format';
import ShareTab from './event/ShareTab';
import MediaTab from './event/MediaTab';
import GuestsTab from './event/GuestsTab';
import SettingsTab from './event/SettingsTab';

export default function EventDetailPage() {
  const id = Number(useParams().id);
  const [ev, setEv] = useState<EventDetail | null>(null);
  const [error, setError] = useState<string | null>(null);

  const { pathname } = useLocation();
  const load = useCallback(() => getEvent(id).then(setEv).catch((e) => setError(e.message)), [id]);
  useEffect(() => { setEv(null); setError(null); load(); }, [load]);
  // counts change while guests upload: refresh when switching tabs
  useEffect(() => { load(); }, [pathname]); // eslint-disable-line

  if (error) return <ErrorNote message={error} />;
  if (!ev) return <Loading />;

  const tab = ({ isActive }: { isActive: boolean }) =>
    `-mb-px border-b-2 px-1 pb-2.5 text-[15px] ${isActive ? 'border-ink font-semibold text-ink' : 'border-transparent text-ink-soft hover:text-ink'}`;

  return (
    <>
      <Link to="/events" className="text-[14px] text-ink-soft hover:text-ink">Events</Link>
      <div className="mb-5 mt-1 flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          <h1 className="flex items-center gap-3 text-[28px] font-extrabold sm:text-[34px]">
            <span className="h-4 w-4 shrink-0 rounded-full" style={{ background: ev.theme_color }} aria-hidden />
            <span className="truncate">{ev.title}</span>
          </h1>
          <p className="mt-1 text-ink-soft">
            {[ev.venue, dateOnly(ev.starts_at), `code ${ev.event_code}`].filter(Boolean).join(', ')}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Pill status={ev.status} />
          {!ev.accepting_uploads && ev.status === 'ACTIVE' && <span className="text-[13px] text-ink-soft">{ev.not_accepting_reason}</span>}
        </div>
      </div>

      <nav className="mb-6 flex gap-6 overflow-x-auto border-b border-line" aria-label="Event sections">
        <NavLink end to="" className={tab}>Share</NavLink>
        <NavLink to="media" className={tab}>
          Uploads <span className="text-ink-faint">{ev.stats.media}</span>
          {ev.stats.pending > 0 && <span className="ml-1.5 rounded bg-safelight px-1.5 text-[12px] font-bold text-ink">{ev.stats.pending}</span>}
        </NavLink>
        <NavLink to="guests" className={tab}>Guests <span className="text-ink-faint">{ev.stats.guests}</span></NavLink>
        <NavLink to="settings" className={tab}>Settings</NavLink>
      </nav>

      <Routes>
        <Route index element={<ShareTab ev={ev} onChange={setEv} />} />
        <Route path="media" element={<MediaTab ev={ev} onChanged={load} />} />
        <Route path="guests" element={<GuestsTab ev={ev} />} />
        <Route path="settings" element={<SettingsTab ev={ev} onChange={setEv} />} />
      </Routes>
    </>
  );
}
