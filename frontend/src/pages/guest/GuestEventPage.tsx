import { CSSProperties, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useParams, useSearchParams } from 'react-router-dom';
import { Lightbox, MediaThumb } from '../../components/MediaViewer';
import { Spinner } from '../../components/ui';
import {
  JoinResult, deleteMine, findMe, gallery as fetchGallery, galleryTags, getPublicEvent, joinEvent, loadGuestToken, myMedia,
  resendCode, saveGuestToken, toJpeg, verifyCode,
} from '../../services/publicService';
import { uploadFile } from '../../services/uploader';
import { ApiError } from '../../services/api';
import { GuestSession, Media, PublicEvent, TagCount } from '../../types/models';
import { IdentificationField, IdentificationStatus, MediaType, ModerationStatus } from '../../types/enums';
import { bytes, dateOnly, dateTime } from '../../utils/format';

type Item = {
  id: string; file: File; preview: string; isVideo: boolean; progress: number;
  status: 'queued' | 'uploading' | 'done' | 'error'; error?: string; media?: Media;
};

/** Black or white text, whichever reads better on the event colour. */
const onColor = (hex: string) => {
  const n = parseInt(hex.slice(1), 16);
  const [r, g, b] = [(n >> 16) & 255, (n >> 8) & 255, n & 255].map((v) => { const c = v / 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b > 0.4 ? '#17162A' : '#FFFFFF';
};

export default function GuestEventPage() {
  const token = useParams().token!;
  const embed = useSearchParams()[0].get('embed') === '1';
  const [ev, setEv] = useState<PublicEvent | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [gt, setGt] = useState<string | null>(() => loadGuestToken(token));
  const [guest, setGuest] = useState<GuestSession | null>(null);
  const [items, setItems] = useState<Item[]>([]);
  const [mine, setMine] = useState<Media[]>([]);
  const [tab, setTab] = useState<'upload' | 'gallery'>('upload');
  const [notice, setNotice] = useState<string | null>(null);
  const [caption, setCaption] = useState('');
  const [viewing, setViewing] = useState<{ list: Media[]; index: number } | null>(null);
  const queueRunning = useRef(false);
  const abort = useRef(new AbortController());
  const itemsRef = useRef<Item[]>([]);
  itemsRef.current = items;
  const claimed = useRef(new Set<string>());
  const captionRef = useRef('');
  captionRef.current = caption;

  const refresh = useCallback(async (guestToken: string | null) => {
    try {
      const e = await getPublicEvent(token, guestToken);
      if (guestToken && !e.guest) { saveGuestToken(token, null); setGt(null); }
      setEv(e); setGuest(e.guest);
      if (guestToken && e.guest) myMedia(token, guestToken).then(setMine).catch(() => {});
    } catch (err) { setLoadError((err as Error).message); }
  }, [token]);

  useEffect(() => { refresh(gt); }, []); // eslint-disable-line

  const uploading = items.some((i) => i.status === 'uploading' || i.status === 'queued');
  useEffect(() => {
    if (!uploading) return;
    const warn = (e: BeforeUnloadEvent) => { e.preventDefault(); e.returnValue = ''; };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [uploading]);

  const needsForm = !!ev && !guest && (ev.identification.status === IdentificationStatus.ACTIVE || ev.requires_pin);

  const onJoined = (r: JoinResult & { verification_required: false }) => {
    saveGuestToken(token, r.guest_token); setGt(r.guest_token); setGuest(r.guest);
    myMedia(token, r.guest_token).then(setMine).catch(() => {});
    getPublicEvent(token, r.guest_token).then(setEv).catch(() => {});
    return r.guest_token;
  };

  /** Anonymous events: join silently the first time someone picks files. */
  const ensureGuest = async (): Promise<string | null> => {
    if (gt && guest) return gt;
    try {
      const r = await joinEvent(token, {});
      if (r.verification_required) return null;
      return onJoined(r);
    } catch (e) { setNotice((e as Error).message); return null; }
  };

  // ---------------------------------------------------------------- upload queue
  const runQueue = useCallback(async (guestToken: string) => {
    if (queueRunning.current) return;
    queueRunning.current = true;
    try {
      for (;;) {
        await new Promise((r) => setTimeout(r, 0)); // let freshly added items render into itemsRef
        const it = itemsRef.current.find((i) => i.status === 'queued' && !claimed.current.has(i.id));
        if (!it) break;
        claimed.current.add(it.id);
        const patch = (p: Partial<Item>) => setItems((cur) => cur.map((x) => (x.id === it.id ? { ...x, ...p } : x)));
        patch({ status: 'uploading' });
        try {
          const media = await uploadFile({
            eventToken: token, guestToken, file: it.file, caption: captionRef.current.trim() || undefined,
            signal: abort.current.signal, onProgress: (p) => patch({ progress: p }),
          });
          patch({ status: 'done', progress: 1, media });
          setMine((m) => [media, ...m]);
        } catch (e) {
          const err = e as ApiError;
          patch({ status: 'error', error: err.message });
          if (err.status === 401) { saveGuestToken(token, null); setGt(null); setGuest(null); break; }
        }
      }
    } finally {
      queueRunning.current = false;
      getPublicEvent(token, guestToken).then((e) => { setEv(e); setGuest(e.guest); }).catch(() => {});
    }
  }, [token]);

  const addFiles = async (fileList: FileList | null) => {
    // copy now: the input is cleared right after this call, which empties the live FileList
    const files = fileList ? Array.from(fileList) : [];
    if (!files.length || !ev) return;
    setNotice(null);
    const guestToken = await ensureGuest();
    if (!guestToken) return;
    const allowed = ev.limits.allowed_media_types;
    const rejected: string[] = [];
    let remaining = guest?.remaining_files ?? ev.limits.max_files_per_guest ?? Infinity;
    remaining -= items.filter((i) => i.status === 'queued' || i.status === 'uploading').length;
    const fresh: Item[] = [];
    for (const f of files) {
      const isVideo = f.type.startsWith('video/') || /\.(mp4|mov|m4v|webm|3gp)$/i.test(f.name);
      const isImage = f.type.startsWith('image/') || /\.(jpe?g|png|gif|webp|heic|heif)$/i.test(f.name);
      if (!isVideo && !isImage) { rejected.push(`${f.name} isn't a photo or video`); continue; }
      if (isVideo && !allowed.includes(MediaType.VIDEO)) { rejected.push(`${f.name}: this event only takes photos`); continue; }
      if (isImage && !allowed.includes(MediaType.IMAGE)) { rejected.push(`${f.name}: this event only takes videos`); continue; }
      if (f.size > ev.limits.max_file_size_bytes) { rejected.push(`${f.name} is larger than ${bytes(ev.limits.max_file_size_bytes)}`); continue; }
      if (remaining <= 0) { rejected.push(`${f.name}: you've reached your upload limit`); continue; }
      remaining--;
      fresh.push({ id: `${f.name}-${f.size}-${Math.random()}`, file: f, preview: URL.createObjectURL(f), isVideo, progress: 0, status: 'queued' });
    }
    if (rejected.length) setNotice(rejected.join('. ') + '.');
    if (!fresh.length) return;
    setItems((cur) => [...fresh, ...cur]);
    setTimeout(() => runQueue(guestToken), 0);
  };

  const retry = (id: string) => {
    claimed.current.delete(id);
    setItems((cur) => cur.map((x) => (x.id === id ? { ...x, status: 'queued', error: undefined, progress: 0 } : x)));
    if (gt) setTimeout(() => runQueue(gt), 0);
  };

  // ---------------------------------------------------------------- render
  if (loadError) return <Shell embed={embed}><Message title="This link isn't working">{loadError}</Message></Shell>;
  if (!ev) return <Shell embed={embed}><div className="flex justify-center py-24 text-ink-soft"><Spinner /></div></Shell>;

  const color = ev.theme_color || '#7c3aed';
  const themed = { '--event': color, '--on-event': onColor(color) } as CSSProperties;
  const canUpload = ev.accepting_uploads;
  const doneCount = items.filter((i) => i.status === 'done').length;
  const sessionUids = new Set(items.map((i) => i.media?.media_uid).filter(Boolean));
  const earlier = mine.filter((m) => !sessionUids.has(m.media_uid));

  return (
    <Shell embed={embed} style={themed}>
      {!embed && (
        <header className="px-5 pb-6 pt-10 text-center" style={{ background: `linear-gradient(180deg, ${color}22, transparent)` }}>
          <p className="text-[14px] text-ink-soft">{ev.host_name} invites you to share</p>
          <h1 className="mx-auto mt-2 max-w-xl text-[34px] font-extrabold leading-[1.05] sm:text-[44px]">{ev.title}</h1>
          <p className="mt-2 text-ink-soft">{[ev.venue, dateOnly(ev.starts_at)].filter(Boolean).join(', ')}</p>
          {ev.welcome_message && <p className="mx-auto mt-4 max-w-md text-[16px]">{ev.welcome_message}</p>}
        </header>
      )}
      {embed && <h1 className="px-4 pt-4 text-[22px] font-extrabold">{ev.title}</h1>}

      {ev.gallery.open && (
        <div className="mx-auto mb-4 flex max-w-xl gap-1 rounded-full bg-paper-sunk p-1 text-[14px] font-medium" role="tablist">
          {(['upload', 'gallery'] as const).map((t) => (
            <button key={t} type="button" role="tab" aria-selected={tab === t} onClick={() => setTab(t)}
              className={`flex-1 rounded-full py-1.5 ${tab === t ? 'bg-white shadow-sm' : 'text-ink-soft'}`}>
              {t === 'upload' ? 'Share yours' : 'Everyone’s photos'}
            </button>
          ))}
        </div>
      )}

      <div className="mx-auto max-w-xl px-4 pb-16">
        {tab === 'gallery' && ev.gallery.open ? (
          <GalleryView token={token} gt={gt} ev={ev} onOpen={(list, index) => setViewing({ list, index })} />
        ) : !canUpload ? (
          <Message title="Uploads are closed">{ev.not_accepting_reason}{ev.gallery.open ? ' You can still look through everyone’s photos.' : ''}</Message>
        ) : needsForm ? (
          <JoinForm ev={ev} token={token} onJoined={onJoined} />
        ) : (
          <>
            <div className="space-y-2">
              <label className="flex w-full cursor-pointer items-center justify-center gap-2 rounded-xl px-5 py-4 text-[17px] font-semibold shadow-sm transition-transform active:scale-[0.99]"
                style={{ background: 'var(--event)', color: 'var(--on-event)' }}>
                <input type="file" multiple className="sr-only"
                  accept={ev.limits.allowed_media_types.map((t) => (t === MediaType.IMAGE ? 'image/*' : 'video/*')).join(',')}
                  onChange={(e) => { addFiles(e.target.files); e.target.value = ''; }} />
                {ev.limits.allowed_media_types.length === 2 ? 'Choose photos and videos' : ev.limits.allowed_media_types[0] === MediaType.IMAGE ? 'Choose photos' : 'Choose videos'}
              </label>
              <div className="grid grid-cols-2 gap-2">
                {ev.limits.allowed_media_types.includes(MediaType.IMAGE) && (
                  <label className="flex cursor-pointer items-center justify-center rounded-xl border border-line bg-white px-3 py-3 font-medium">
                    <input type="file" accept="image/*" capture="environment" className="sr-only" onChange={(e) => { addFiles(e.target.files); e.target.value = ''; }} />
                    Take a photo
                  </label>
                )}
                {ev.limits.allowed_media_types.includes(MediaType.VIDEO) && (
                  <label className="flex cursor-pointer items-center justify-center rounded-xl border border-line bg-white px-3 py-3 font-medium">
                    <input type="file" accept="video/*" capture="environment" className="sr-only" onChange={(e) => { addFiles(e.target.files); e.target.value = ''; }} />
                    Record a video
                  </label>
                )}
              </div>
              {ev.allow_captions && (
                <input className="input" placeholder="Add a note to your uploads (optional)" value={caption} maxLength={500}
                  onChange={(e) => setCaption(e.target.value)} aria-label="Note for uploads" />
              )}
              <p className="text-center text-[13px] text-ink-soft">
                Up to {bytes(ev.limits.max_file_size_bytes)} per file
                {ev.limits.max_video_duration_seconds ? `, videos up to ${Math.round(ev.limits.max_video_duration_seconds / 6) / 10} min` : ''}
                {guest?.remaining_files !== null && guest?.remaining_files !== undefined ? `. You can send ${guest.remaining_files} more.` : '.'}
                {ev.moderation_mode === 'MANUAL' ? ' The host checks uploads before they appear in the gallery.' : ''}
              </p>
            </div>

            {notice && <p role="alert" className="mt-4 rounded-lg bg-danger-tint px-3 py-2 text-[14px] text-danger">{notice}</p>}

            {items.length > 0 && (
              <section className="mt-8">
                <h2 className="mb-2 flex items-baseline justify-between text-[18px] font-bold">
                  <span>{uploading ? 'Sending…' : 'Sent'}</span>
                  <span className="font-sans text-[14px] font-normal text-ink-soft">{doneCount} of {items.length} done</span>
                </h2>
                <ul className="filmstrip grid grid-cols-3 gap-1 rounded-sm">
                  {items.map((it) => <Frame key={it.id} item={it} onRetry={() => retry(it.id)} />)}
                </ul>
                {!uploading && doneCount > 0 && <p className="mt-3 text-center font-medium" style={{ color: 'var(--event)' }}>Thank you! The host has your {doneCount === 1 ? 'upload' : `${doneCount} uploads`}.</p>}
              </section>
            )}

            {earlier.length > 0 && (
              <section className="mt-10">
                <h2 className="mb-2 text-[18px] font-bold">Sent earlier</h2>
                <ul className="grid grid-cols-3 gap-1.5">
                  {earlier.map((m, i) => (
                    <li key={m.media_uid} className="relative">
                      <button type="button" className="block w-full" onClick={() => setViewing({ list: earlier, index: i })}>
                        <MediaThumb m={m} className="aspect-square rounded" />
                      </button>
                      {m.moderation_status !== ModerationStatus.APPROVED && (
                        <span className="absolute left-1 top-1 rounded bg-white/90 px-1.5 text-[11px] font-semibold">
                          {m.moderation_status === ModerationStatus.PENDING ? 'Waiting for host' : 'Not shown'}
                        </span>
                      )}
                    </li>
                  ))}
                </ul>
              </section>
            )}
          </>
        )}
      </div>

      {viewing && (
        <Lightbox items={viewing.list} index={viewing.index} onClose={() => setViewing(null)}
          onIndex={(index) => setViewing({ ...viewing, index })}
          actions={(m) => (m.is_mine && ev.allow_guest_delete_own && gt) ? (
            <button type="button" className="rounded-md bg-white/10 px-3 py-1.5 hover:bg-white/20" onClick={async () => {
              if (!confirm('Delete this upload?')) return;
              try {
                await deleteMine(token, gt, m.media_uid);
                setMine((x) => x.filter((y) => y.media_uid !== m.media_uid));
                setItems((x) => x.filter((y) => y.media?.media_uid !== m.media_uid));
                setViewing(null);
              } catch (e) { alert((e as Error).message); }
            }}>Delete</button>
          ) : null} />
      )}
    </Shell>
  );
}

function Shell({ children, embed, style }: { children: React.ReactNode; embed: boolean; style?: CSSProperties }) {
  return (
    <div className="min-h-screen bg-paper" style={style}>
      {children}
      {!embed && <footer className="pb-8 text-center text-[12px] text-ink-faint">Shared with EventDrop</footer>}
    </div>
  );
}

function Message({ title, children }: { title: string; children?: React.ReactNode }) {
  return (
    <div className="mx-auto max-w-md px-5 py-16 text-center">
      <h1 className="text-[26px] font-extrabold">{title}</h1>
      {children && <p className="mt-2 text-ink-soft">{children}</p>}
    </div>
  );
}

/** A frame in the film strip. It "develops" from grey and soft to full colour as the upload progresses. */
function Frame({ item, onRetry }: { item: Item; onRetry: () => void }) {
  const p = item.status === 'done' ? 1 : item.progress;
  const filter = item.status === 'error' ? 'grayscale(1) brightness(0.5)'
    : `grayscale(${1 - p}) blur(${(1 - p) * 5}px) brightness(${0.55 + 0.45 * p}) contrast(${0.8 + 0.2 * p})`;
  return (
    <li className="relative aspect-square overflow-hidden bg-[#2a2840]">
      {item.isVideo
        ? <video src={item.preview} muted playsInline preload="metadata" className="developing h-full w-full object-cover" style={{ filter }} />
        : <img src={item.preview} alt="" className="developing h-full w-full object-cover" style={{ filter }} />}
      {item.status !== 'done' && item.status !== 'error' && (
        <span className="absolute inset-x-1.5 bottom-1.5 h-1 overflow-hidden rounded-full bg-white/25">
          <span className="block h-full rounded-full transition-all" style={{ width: `${Math.round(p * 100)}%`, background: 'var(--event)' }} />
        </span>
      )}
      {item.status === 'done' && (
        <span className="absolute right-1 top-1 flex h-5 w-5 items-center justify-center rounded-full text-[12px] font-bold" style={{ background: 'var(--event)', color: 'var(--on-event)' }} aria-label="Sent">✓</span>
      )}
      {item.status === 'error' && (
        <div className="absolute inset-0 flex flex-col items-center justify-center gap-1 p-1.5 text-center text-[11px] leading-tight text-white">
          <span>{item.error}</span>
          <button type="button" onClick={onRetry} className="rounded bg-white/20 px-2 py-0.5 font-semibold">Try again</button>
        </div>
      )}
    </li>
  );
}

/** "Find photos of me": consent, then a selfie that is downscaled in the browser and sent once. */
function FindMe({ token, gt, onResults }: { token: string; gt: string | null; onResults: (m: Media[]) => void }) {
  const [open, setOpen] = useState(false);
  const [agreed, setAgreed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const search = async (file: File | undefined) => {
    if (!file) return;
    setBusy(true); setError(null);
    try { onResults((await findMe(token, gt, await toJpeg(file))).items); }
    catch (e) { setError((e as Error).message); }
    finally { setBusy(false); }
  };

  if (!open) {
    return (
      <button type="button" onClick={() => setOpen(true)}
        className="mb-4 w-full rounded-xl border border-line bg-white px-4 py-3 text-left">
        <span className="block font-semibold">Find photos of me</span>
        <span className="block text-[13.5px] text-ink-soft">Take a selfie and we'll show the photos you appear in.</span>
      </button>
    );
  }
  return (
    <div className="mb-4 space-y-3 rounded-xl bg-white p-4 shadow-sm">
      <h2 className="text-[18px] font-bold">Find photos of me</h2>
      <label className="flex items-start gap-3 text-[14px]">
        <input type="checkbox" className="mt-1 h-4 w-4 shrink-0" checked={agreed} onChange={(e) => setAgreed(e.target.checked)} />
        <span>I agree that my selfie is compared with faces in this event's photos to find me. The selfie is used for this search only and isn't saved.</span>
      </label>
      {error && <p role="alert" className="text-[14px] text-danger">{error}</p>}
      <label className={`flex w-full items-center justify-center rounded-xl px-5 py-3 font-semibold ${agreed && !busy ? 'cursor-pointer' : 'pointer-events-none opacity-50'}`}
        style={{ background: 'var(--event)', color: 'var(--on-event)' }}>
        <input type="file" accept="image/*" capture="user" className="sr-only" disabled={!agreed || busy}
          onChange={(e) => { search(e.target.files?.[0]); e.target.value = ''; }} />
        {busy ? 'Looking for you…' : 'Take or choose a selfie'}
      </label>
      <button type="button" className="text-[14px] text-ink-soft underline" onClick={() => setOpen(false)}>Cancel</button>
    </div>
  );
}

function JoinForm({ ev, token, onJoined }: { ev: PublicEvent; token: string; onJoined: (r: JoinResult & { verification_required: false }) => void }) {
  const fields = ev.identification.status === IdentificationStatus.ACTIVE ? ev.identification.fields : [];
  const [v, setV] = useState({ name: '', email: '', phone: '', pin: '' });
  const [otp, setOtp] = useState<{ guest_uid: string; channel: string; destination: string } | null>(null);
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [resent, setResent] = useState(false);

  const join = async () => {
    setBusy(true); setError(null);
    try {
      const r = await joinEvent(token, v);
      if (r.verification_required) setOtp(r); else onJoined(r);
    } catch (e) { setError((e as Error).message); }
    finally { setBusy(false); }
  };
  const verify = async () => {
    if (!otp) return;
    setBusy(true); setError(null);
    try {
      const r = await verifyCode(token, otp.guest_uid, code.trim());
      if (!r.verification_required) onJoined(r);
    } catch (e) { setError((e as Error).message); }
    finally { setBusy(false); }
  };

  const primary = 'w-full rounded-xl px-5 py-3.5 text-[16px] font-semibold disabled:opacity-60';
  if (otp) {
    return (
      <div className="space-y-4 rounded-xl bg-white p-5 shadow-sm" onKeyDown={(e) => e.key === 'Enter' && verify()}>
        <h2 className="text-[22px] font-bold">Enter your code</h2>
        <p className="text-ink-soft">We sent a code by {otp.channel === 'EMAIL' ? 'email' : 'SMS'} to {otp.destination}.</p>
        <input className="input text-center text-[24px] tracking-[0.4em]" inputMode="numeric" autoComplete="one-time-code" maxLength={8}
          value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} aria-label="Verification code" autoFocus />
        {error && <p role="alert" className="text-[14px] text-danger">{error}</p>}
        <button type="button" className={primary} style={{ background: 'var(--event)', color: 'var(--on-event)' }} disabled={busy || code.length < 4} onClick={verify}>
          {busy ? 'Checking…' : 'Continue'}
        </button>
        <div className="flex justify-between text-[14px]">
          <button type="button" className="text-ink-soft underline" onClick={() => { setOtp(null); setCode(''); }}>Change details</button>
          <button type="button" className="text-ink-soft underline disabled:no-underline" disabled={resent} onClick={async () => {
            try { await resendCode(token, otp.guest_uid); setResent(true); setTimeout(() => setResent(false), 30000); }
            catch (e) { setError((e as Error).message); }
          }}>{resent ? 'Code sent' : 'Send a new code'}</button>
        </div>
      </div>
    );
  }
  return (
    <div className="space-y-4 rounded-xl bg-white p-5 shadow-sm" onKeyDown={(e) => e.key === 'Enter' && join()}>
      <h2 className="text-[22px] font-bold">Before you share</h2>
      <p className="text-ink-soft">{fields.length ? 'The host would like to know who sent each photo.' : 'Enter the event PIN shown next to the QR code.'}</p>
      {fields.includes(IdentificationField.NAME) && <label className="block"><span className="mb-1 block text-[14px] font-medium">Your name</span><input className="input" autoComplete="name" value={v.name} onChange={(e) => setV({ ...v, name: e.target.value })} /></label>}
      {fields.includes(IdentificationField.EMAIL) && <label className="block"><span className="mb-1 block text-[14px] font-medium">Email</span><input className="input" type="email" autoComplete="email" value={v.email} onChange={(e) => setV({ ...v, email: e.target.value })} /></label>}
      {fields.includes(IdentificationField.PHONE) && <label className="block"><span className="mb-1 block text-[14px] font-medium">Phone number</span><input className="input" type="tel" autoComplete="tel" placeholder="0712 345 678" value={v.phone} onChange={(e) => setV({ ...v, phone: e.target.value })} /></label>}
      {ev.requires_pin && <label className="block"><span className="mb-1 block text-[14px] font-medium">Event PIN</span><input className="input" inputMode="numeric" value={v.pin} onChange={(e) => setV({ ...v, pin: e.target.value })} /></label>}
      {error && <p role="alert" className="text-[14px] text-danger">{error}</p>}
      <button type="button" className={primary} style={{ background: 'var(--event)', color: 'var(--on-event)' }} disabled={busy} onClick={join}>
        {busy ? 'One moment…' : ev.identification.verification_method !== 'NONE' ? 'Send me a code' : 'Continue'}
      </button>
    </div>
  );
}

function GalleryView({ token, gt, ev, onOpen }: { token: string; gt: string | null; ev: PublicEvent; onOpen: (list: Media[], index: number) => void }) {
  const [items, setItems] = useState<Media[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [tags, setTags] = useState<TagCount[]>([]);
  const [tag, setTag] = useState<string | null>(null);
  const [mine, setMine] = useState<Media[] | null>(null);

  const load = useCallback((p: number) => {
    setLoading(true);
    fetchGallery(token, gt, p, tag)
      .then((r) => { setItems((cur) => (p === 1 ? r.items : [...cur, ...r.items])); setTotal(r.total); setPage(p); })
      .catch((e) => setError(e.message)).finally(() => setLoading(false));
  }, [token, gt, tag]);
  useEffect(() => { load(1); }, [load]);
  useEffect(() => { if (ev.ai_tags) galleryTags(token, gt).then(setTags).catch(() => setTags([])); }, [token, gt, ev.ai_tags]);

  const latest = useMemo(() => items[0]?.date_created, [items]);
  if (error) return <Message title="The gallery isn't available">{error}</Message>;
  if (mine) {
    return (
      <>
        <div className="mb-3 flex items-center justify-between gap-2">
          <h2 className="text-[18px] font-bold">{mine.length ? `You're in ${mine.length} ${mine.length === 1 ? 'photo' : 'photos'}` : 'No photos of you yet'}</h2>
          <button type="button" className="text-[14px] text-ink-soft underline" onClick={() => setMine(null)}>Back to everyone</button>
        </div>
        {mine.length === 0 && <p className="text-ink-soft">Try again later as more photos come in, or use a clearer, front-facing selfie.</p>}
        <ul className="grid grid-cols-3 gap-1.5">
          {mine.map((m, i) => (
            <li key={m.media_uid}>
              <button type="button" className="block w-full" onClick={() => onOpen(mine, i)}><MediaThumb m={m} className="aspect-square rounded" /></button>
            </li>
          ))}
        </ul>
      </>
    );
  }
  return (
    <>
      {ev.face_search && <FindMe token={token} gt={gt} onResults={setMine} />}
      {tags.length > 0 && (
        <div className="-mx-4 mb-3 flex gap-1.5 overflow-x-auto px-4 pb-1" aria-label="Filter by tag">
          {tags.slice(0, 20).map((t) => (
            <button key={t.tag} type="button" onClick={() => setTag(tag === t.tag ? null : t.tag)} aria-pressed={tag === t.tag}
              className="shrink-0 rounded-full border px-3 py-1 text-[13.5px]"
              style={tag === t.tag ? { background: 'var(--event)', color: 'var(--on-event)', borderColor: 'transparent' } : { borderColor: '#DCDDE3', background: '#fff' }}>
              {t.tag}
            </button>
          ))}
        </div>
      )}
      {!loading && items.length === 0 && <Message title={tag ? `Nothing tagged “${tag}”` : 'Nothing here yet'}>{tag ? '' : 'Be the first to share a photo.'}</Message>}
      {items.length > 0 && <p className="mb-2 text-[13px] text-ink-soft">{total} photos and videos{tag ? ` tagged “${tag}”` : ''}, latest {dateTime(latest)}</p>}
      <ul className="grid grid-cols-3 gap-1.5">
        {items.map((m, i) => (
          <li key={m.media_uid}>
            <button type="button" className="block w-full" onClick={() => onOpen(items, i)} aria-label={m.caption ?? 'Open'}>
              <MediaThumb m={m} className="aspect-square rounded" />
            </button>
          </li>
        ))}
      </ul>
      {loading && <div className="flex justify-center py-8 text-ink-soft"><Spinner /></div>}
      {!loading && items.length < total && (
        <button type="button" className="mt-4 w-full rounded-xl border border-line bg-white py-3 font-medium" onClick={() => load(page + 1)}>Show more</button>
      )}
    </>
  );
}
