import { useEffect, useState } from 'react';
import { Button, ErrorNote, Modal, copyText, useToast } from '../../components/ui';
import { apiBlobUrl, saveBlobUrl } from '../../services/api';
import { rotateLink, rotateSlideshowLink, setEventStatus } from '../../services/eventService';
import { EventDetail } from '../../types/models';
import { bytes } from '../../utils/format';

export default function ShareTab({ ev, onChange }: { ev: EventDetail; onChange: (e: EventDetail) => void }) {
  const toast = useToast();
  const [qr, setQr] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [confirmRotate, setConfirmRotate] = useState(false);

  useEffect(() => {
    let url: string | null = null;
    apiBlobUrl(`/events/${ev.id}/qr?size=720`)
      .then((u) => { url = u; setQr(u); }).catch((e) => setError(e.message));
    return () => { if (url) URL.revokeObjectURL(url); };
  }, [ev.id, ev.upload_token, ev.theme_color]);

  const download = async (path: string, name: string, key: string) => {
    setBusy(key);
    try { const u = await apiBlobUrl(path); saveBlobUrl(u, name); setTimeout(() => URL.revokeObjectURL(u), 5000); }
    catch (e) { toast((e as Error).message, 'error'); }
    finally { setBusy(null); }
  };

  const changeStatus = async (status: string) => {
    setBusy(status);
    try { onChange(await setEventStatus(ev.id, status)); toast(status === 'ACTIVE' ? 'Uploads opened' : status === 'CLOSED' ? 'Uploads closed' : 'Event archived'); }
    catch (e) { toast((e as Error).message, 'error'); }
    finally { setBusy(null); }
  };

  const s = ev.stats;
  return (
    <div className="grid gap-8 lg:grid-cols-[minmax(0,340px)_1fr]">
      <div>
        <div className="rounded-xl border border-line bg-white p-5">
          {qr ? <img src={qr} alt={`QR code for ${ev.title}`} className="mx-auto aspect-square w-full max-w-[300px]" /> : <div className="aspect-square w-full animate-pulse rounded bg-paper-sunk" />}
          <p className="mt-3 text-center font-display text-[15px] font-bold tracking-wide">{ev.event_code}</p>
        </div>
        <ErrorNote message={error} />
        <div className="mt-3 grid grid-cols-2 gap-2">
          <Button busy={busy === 'png'} onClick={() => download(`/events/${ev.id}/qr?size=1200&download=1`, `${ev.event_code}-qr.png`, 'png')}>QR as PNG</Button>
          <Button busy={busy === 'svg'} onClick={() => download(`/events/${ev.id}/qr?format=svg&download=1`, `${ev.event_code}-qr.svg`, 'svg')}>QR as SVG</Button>
          <Button busy={busy === 'poster'} onClick={() => download(`/events/${ev.id}/poster?download=1`, `${ev.event_code}-poster.pdf`, 'poster')}>A4 poster</Button>
          <Button busy={busy === 'cards'} onClick={() => download(`/events/${ev.id}/poster?layout=cards&download=1`, `${ev.event_code}-table-cards.pdf`, 'cards')}>Table cards</Button>
        </div>
      </div>

      <div className="space-y-8">
        <section>
          <h2 className="text-xl font-bold">Upload link</h2>
          <p className="text-ink-soft">The QR code opens this page. You can also send it in a group chat.</p>
          <div className="mt-2 flex gap-2">
            <input readOnly className="input font-medium" value={ev.links.upload_url} onFocus={(e) => e.target.select()} aria-label="Upload link" />
            <Button onClick={() => { copyText(ev.links.upload_url); toast('Link copied'); }}>Copy</Button>
            <a className="inline-flex items-center rounded-md border border-line bg-paper-raised px-4 py-2 font-medium hover:border-ink-faint" href={ev.links.upload_url} target="_blank" rel="noreferrer">Open</a>
          </div>
        </section>

        <section>
          <h2 className="text-xl font-bold">Slideshow for the venue</h2>
          <p className="text-ink-soft">Open this on a TV or projector. Approved photos play in a loop and new ones appear within seconds. Press F for full screen.</p>
          <div className="mt-2 flex flex-wrap gap-2">
            <input readOnly className="input min-w-0 flex-1 font-medium" value={ev.links.slideshow_url} onFocus={(e) => e.target.select()} aria-label="Slideshow link" />
            <Button onClick={() => { copyText(ev.links.slideshow_url); toast('Slideshow link copied'); }}>Copy</Button>
            <a className="inline-flex items-center rounded-md border border-line bg-paper-raised px-4 py-2 font-medium hover:border-ink-faint" href={ev.links.slideshow_url} target="_blank" rel="noreferrer">Open</a>
          </div>
          <button type="button" className="mt-1.5 text-[13px] text-ink-soft underline underline-offset-2" onClick={async () => {
            try { onChange(await rotateSlideshowLink(ev.id)); toast('New slideshow link created'); } catch (e) { toast((e as Error).message, 'error'); }
          }}>Replace this link</button>
          <span className="text-[13px] text-ink-soft"> if it was shared somewhere it shouldn't be. Screens using the old link stop updating.</span>
        </section>

        <section>
          <h2 className="text-xl font-bold">So far</h2>
          <dl className="mt-2 grid grid-cols-2 gap-x-6 gap-y-3 sm:grid-cols-4">
            {[['Photos', s.images], ['Videos', s.videos], ['Guests who uploaded', `${s.guests_with_uploads} of ${s.guests}`], ['Storage used', bytes(s.total_bytes)]].map(([k, v]) => (
              <div key={k as string}><dt className="text-[13px] text-ink-soft">{k}</dt><dd className="font-display text-[26px] font-bold">{v}</dd></div>
            ))}
          </dl>
          {s.pending > 0 && <p className="mt-3 rounded-md bg-safelight-tint px-3 py-2 text-[14px] text-safelight-ink">{s.pending} uploads are waiting for your approval in Uploads.</p>}
          {s.sync_failed > 0 && <p className="mt-3 rounded-md bg-danger-tint px-3 py-2 text-[14px] text-danger">{s.sync_failed} files could not be copied to {ev.storage.display_name ?? 'your cloud drive'}. Check the connection in Cloud storage.</p>}
        </section>

        <section>
          <h2 className="text-xl font-bold">Add to another website</h2>
          <p className="text-ink-soft">Paste this where you want the upload form to appear, for example on your event page.</p>
          <div className="mt-2 flex gap-2">
            <textarea readOnly className="input h-20 font-mono text-[12.5px]" value={ev.links.embed_html} aria-label="Embed code" />
            <Button onClick={() => { copyText(ev.links.embed_html); toast('Embed code copied'); }}>Copy</Button>
          </div>
        </section>

        <section className="border-t border-line pt-6">
          <h2 className="text-xl font-bold">Event status</h2>
          <div className="mt-3 flex flex-wrap gap-2">
            {ev.status !== 'ACTIVE' && <Button variant="primary" busy={busy === 'ACTIVE'} onClick={() => changeStatus('ACTIVE')}>Open for uploads</Button>}
            {ev.status === 'ACTIVE' && <Button busy={busy === 'CLOSED'} onClick={() => changeStatus('CLOSED')}>Close uploads</Button>}
            {ev.status !== 'ARCHIVED' && <Button variant="ghost" busy={busy === 'ARCHIVED'} onClick={() => changeStatus('ARCHIVED')}>Archive</Button>}
            <Button variant="ghost" onClick={() => setConfirmRotate(true)}>Replace QR code</Button>
          </div>
          <p className="mt-2 text-[13px] text-ink-soft">Closing keeps the gallery available but stops new uploads.</p>
        </section>
      </div>

      <Modal title="Replace the QR code?" open={confirmRotate} onClose={() => setConfirmRotate(false)}
        footer={<><Button onClick={() => setConfirmRotate(false)}>Keep current code</Button>
          <Button variant="danger" busy={busy === 'rotate'} onClick={async () => {
            setBusy('rotate');
            try { onChange(await rotateLink(ev.id)); toast('New QR code created'); setConfirmRotate(false); }
            catch (e) { toast((e as Error).message, 'error'); } finally { setBusy(null); }
          }}>Replace QR code</Button></>}>
        <p>Printed posters and shared links with the current code will stop working. Uploads already received are kept.</p>
      </Modal>
    </div>
  );
}
