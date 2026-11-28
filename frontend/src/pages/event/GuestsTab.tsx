import { useEffect, useState } from 'react';
import { Button, Empty, ErrorNote, Loading, Pill, useToast } from '../../components/ui';
import { blockGuest, listGuests } from '../../services/eventService';
import { EventDetail, Guest } from '../../types/models';
import { bytes, dateTime } from '../../utils/format';

export default function GuestsTab({ ev }: { ev: EventDetail }) {
  const toast = useToast();
  const [guests, setGuests] = useState<Guest[]>([]);
  const [total, setTotal] = useState(0);
  const [q, setQ] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = () => listGuests(ev.id, q).then((p) => { setGuests(p.items); setTotal(p.total); }).catch((e) => setError(e.message)).finally(() => setLoading(false));
  useEffect(() => { setLoading(true); const t = setTimeout(load, q ? 250 : 0); return () => clearTimeout(t); }, [ev.id, q]); // eslint-disable-line

  const toggleBlock = async (g: Guest) => {
    try {
      await blockGuest(ev.id, g.id, g.status !== 'BLOCKED');
      toast(g.status === 'BLOCKED' ? 'Guest can upload again' : 'Guest blocked from uploading');
      load();
    } catch (e) { toast((e as Error).message, 'error'); }
  };

  return (
    <>
      <div className="mb-4 flex flex-wrap items-center gap-3">
        <p className="text-ink-soft">{total} people have joined{ev.effective_limits.max_guests ? ` (limit ${ev.effective_limits.max_guests})` : ''}.</p>
        <input className="input ml-auto max-w-xs" placeholder="Search name, email or phone" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search guests" />
      </div>
      <ErrorNote message={error} />
      {loading ? <Loading /> : guests.length === 0 ? <Empty title="No guests yet">Guests appear here once they open the upload page.</Empty> : (
        <div className="overflow-x-auto rounded-lg border border-line bg-paper-raised">
          <table className="w-full text-left text-[14px]">
            <thead className="border-b border-line text-[13px] text-ink-soft">
              <tr><th className="px-4 py-2 font-medium">Guest</th><th className="px-4 py-2 font-medium">Contact</th><th className="px-4 py-2 font-medium">Uploads</th><th className="px-4 py-2 font-medium">Last seen</th><th className="px-4 py-2" /></tr>
            </thead>
            <tbody className="divide-y divide-line">
              {guests.map((g) => (
                <tr key={g.id}>
                  <td className="px-4 py-2.5"><span className="font-medium">{g.display_name || 'Anonymous'}</span> {g.status !== 'ACTIVE' && <Pill status={g.status} />}</td>
                  <td className="px-4 py-2.5 text-ink-soft">{[g.email, g.phone_no ? `+${g.phone_no}` : null].filter(Boolean).join(', ') || '—'}{g.is_verified && <span className="ml-1 text-teal" title="Verified">✓</span>}</td>
                  <td className="px-4 py-2.5">{g.media_count} <span className="text-ink-soft">({bytes(g.total_bytes)})</span></td>
                  <td className="px-4 py-2.5 text-ink-soft">{dateTime(g.last_seen_at)}</td>
                  <td className="px-4 py-2.5 text-right"><Button size="sm" variant={g.status === 'BLOCKED' ? 'secondary' : 'ghost'} onClick={() => toggleBlock(g)}>{g.status === 'BLOCKED' ? 'Unblock' : 'Block'}</Button></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}
