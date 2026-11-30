import { CSSProperties, useCallback, useEffect, useRef, useState } from 'react';
import { useParams } from 'react-router-dom';
import { slideshowFeed } from '../../services/publicService';
import { SlideItem, SlideshowFeed } from '../../types/models';
import { MediaType } from '../../types/enums';

const POLL_MS = 5000;
const FULL_REFRESH_MS = 120_000;
const MAX_VIDEO_SECONDS = 30;

/**
 * Venue screen. Open the slideshow link on a TV or projector and press F (or the button) for full screen.
 * New uploads are shown next, then everything loops.
 */
export default function SlideshowPage() {
  const token = useParams().token!;
  const [feed, setFeed] = useState<SlideshowFeed | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [offline, setOffline] = useState(false);
  const [layers, setLayers] = useState<[SlideItem | null, SlideItem | null]>([null, null]);
  const [front, setFront] = useState<0 | 1>(0);
  const [fresh, setFresh] = useState<Set<number>>(new Set());
  const [paused, setPaused] = useState(false);
  const [idle, setIdle] = useState(false);

  const playlist = useRef<SlideItem[]>([]);
  const priority = useRef<SlideItem[]>([]);
  const pos = useRef(-1);
  const cursor = useRef(0);
  const timer = useRef<number>();
  const feedRef = useRef<SlideshowFeed | null>(null);
  const frontRef = useRef<0 | 1>(0);

  // ---------------------------------------------------------------- data
  const fullLoad = useCallback(async () => {
    try {
      const f = await slideshowFeed(token);
      feedRef.current = f;
      setFeed(f);
      const currentUid = playlist.current[pos.current]?.media_uid;
      playlist.current = f.items;
      pos.current = Math.max(-1, f.items.findIndex((i) => i.media_uid === currentUid));
      priority.current = priority.current.filter((p) => f.items.some((i) => i.media_uid === p.media_uid));
      cursor.current = f.cursor;
      setOffline(false);
      setError(null);
    } catch (e) {
      if (!feedRef.current) setError((e as Error).message);
      else setOffline(true);
    }
  }, [token]);

  const poll = useCallback(async () => {
    if (!feedRef.current) return;
    try {
      const f = await slideshowFeed(token, cursor.current);
      if (f.items.length) {
        playlist.current = [...playlist.current, ...f.items];
        priority.current = [...priority.current, ...f.items];
        setFresh((s) => new Set([...s, ...f.items.map((i) => i.id)]));
      }
      cursor.current = Math.max(cursor.current, f.cursor);
      feedRef.current = { ...feedRef.current, settings: f.settings, event: f.event, total: f.total };
      setFeed(feedRef.current);
      setOffline(false);
    } catch {
      setOffline(true);
    }
  }, [token]);

  useEffect(() => {
    fullLoad();
    const p = window.setInterval(poll, POLL_MS);
    const r = window.setInterval(fullLoad, FULL_REFRESH_MS);
    return () => { clearInterval(p); clearInterval(r); };
  }, [fullLoad, poll]);

  // ---------------------------------------------------------------- playback
  const pickNext = (): SlideItem | null => {
    const next = priority.current.shift();
    if (next) {
      pos.current = playlist.current.findIndex((i) => i.media_uid === next.media_uid);
      return next;
    }
    if (!playlist.current.length) return null;
    pos.current = (pos.current + 1) % playlist.current.length;
    return playlist.current[pos.current];
  };

  const advance = useCallback(() => {
    const item = pickNext();
    if (!item) { timer.current = window.setTimeout(advance, 2000); return; }
    const show = () => {
      const back: 0 | 1 = frontRef.current === 0 ? 1 : 0;
      setLayers((l) => { const n: [SlideItem | null, SlideItem | null] = [l[0], l[1]]; n[back] = item; return n; });
      frontRef.current = back;
      setFront(back);
      const seconds = feedRef.current?.settings.interval_seconds ?? 8;
      if (item.media_type === MediaType.IMAGE) {
        timer.current = window.setTimeout(advance, seconds * 1000);
        window.setTimeout(() => setFresh((s) => { const n = new Set(s); n.delete(item.id); return n; }), seconds * 1000);
      } else {
        // videos advance on 'ended'; this is the safety net
        const dur = Math.min(MAX_VIDEO_SECONDS, Math.max(seconds, Number(item.duration_seconds ?? seconds)));
        timer.current = window.setTimeout(advance, (dur + 1) * 1000);
      }
    };
    if (item.media_type === MediaType.IMAGE) {
      const img = new Image();
      img.onload = show;
      img.onerror = () => { timer.current = window.setTimeout(advance, 300); };
      img.src = item.display_url;
    } else {
      show();
    }
  }, []);

  useEffect(() => {
    if (!feed || paused) return;
    if (!timer.current) advance();
    return () => { clearTimeout(timer.current); timer.current = undefined; };
  }, [feed !== null, paused, advance]); // eslint-disable-line react-hooks/exhaustive-deps

  const skip = (dir: 1 | -1) => {
    clearTimeout(timer.current);
    if (dir === -1) pos.current = Math.max(-1, pos.current - 2);
    advance();
  };

  // ---------------------------------------------------------------- screen controls
  useEffect(() => {
    let lock: { release: () => Promise<void> } | null = null;
    const nav = navigator as Navigator & { wakeLock?: { request: (t: 'screen') => Promise<{ release: () => Promise<void> }> } };
    const request = () => nav.wakeLock?.request('screen').then((l) => { lock = l; }).catch(() => {});
    request();
    const onVis = () => document.visibilityState === 'visible' && request();
    document.addEventListener('visibilitychange', onVis);
    return () => { document.removeEventListener('visibilitychange', onVis); lock?.release().catch(() => {}); };
  }, []);

  useEffect(() => {
    let t = window.setTimeout(() => setIdle(true), 3000);
    const wake = () => { setIdle(false); clearTimeout(t); t = window.setTimeout(() => setIdle(true), 3000); };
    const onKey = (e: KeyboardEvent) => {
      wake();
      if (e.key === 'f' || e.key === 'F') toggleFullscreen();
      if (e.key === ' ') { e.preventDefault(); setPaused((p) => !p); }
      if (e.key === 'ArrowRight') skip(1);
      if (e.key === 'ArrowLeft') skip(-1);
    };
    window.addEventListener('mousemove', wake);
    window.addEventListener('keydown', onKey);
    return () => { clearTimeout(t); window.removeEventListener('mousemove', wake); window.removeEventListener('keydown', onKey); };
  }, []); // eslint-disable-line react-hooks/exhaustive-deps

  const toggleFullscreen = () => {
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
    else document.documentElement.requestFullscreen().catch(() => {});
  };

  // ---------------------------------------------------------------- render
  if (error) {
    return <div className="flex min-h-screen items-center justify-center bg-[#0d0c18] p-10 text-center text-white/80">{error}</div>;
  }
  if (!feed) return <div className="min-h-screen bg-[#0d0c18]" />;

  const accent = feed.event.theme_color || '#7c3aed';
  const current = layers[front];
  const empty = feed.total === 0;

  return (
    <div className={`relative h-screen w-screen overflow-hidden bg-[#0d0c18] text-white ${idle ? 'cursor-none' : ''}`}
      style={{ '--accent': accent } as CSSProperties}>
      {([0, 1] as const).map((i) => (
        <Slide key={i} item={layers[i]} visible={front === i && !empty} onVideoEnd={() => front === i && skip(1)} paused={paused} />
      ))}

      {empty && (
        <div className="absolute inset-0 flex flex-col items-center justify-center gap-8 p-10 text-center">
          <h1 className="max-w-4xl font-display text-[6vw] font-extrabold leading-[1.02]">{feed.event.title}</h1>
          <p className="text-[2vw] text-white/75">Photos will appear here as soon as guests share them.</p>
          {feed.settings.show_qr && <QrCard feed={feed} big />}
        </div>
      )}

      {!empty && (
        <>
          <div className="pointer-events-none absolute inset-x-0 top-0 h-40 bg-gradient-to-b from-black/55 to-transparent" />
          <div className="pointer-events-none absolute inset-x-0 bottom-0 h-56 bg-gradient-to-t from-black/70 to-transparent" />
          <p className="absolute left-[3vw] top-[3vh] font-display text-[clamp(18px,2vw,34px)] font-bold drop-shadow">{feed.event.title}</p>
          {current && (
            <div className="absolute bottom-[4vh] left-[3vw] max-w-[55vw] drop-shadow-lg">
              {fresh.has(current.id) && (
                <span className="mb-3 inline-block rounded-full px-3 py-1 text-[clamp(13px,1.1vw,20px)] font-semibold" style={{ background: accent }}>Just shared</span>
              )}
              {current.caption && <p className="font-display text-[clamp(20px,2.4vw,44px)] font-bold leading-tight">{current.caption}</p>}
              {current.uploader_name && <p className="mt-1 text-[clamp(14px,1.4vw,26px)] text-white/85">by {current.uploader_name}</p>}
            </div>
          )}
          {feed.settings.show_qr && feed.event.accepting_uploads && <div className="absolute bottom-[4vh] right-[3vw]"><QrCard feed={feed} /></div>}
        </>
      )}

      <div className={`absolute right-4 top-4 flex gap-2 transition-opacity ${idle ? 'opacity-0' : 'opacity-100'}`}>
        {offline && <span className="rounded-md bg-black/60 px-3 py-1.5 text-[13px]">Reconnecting…</span>}
        <button type="button" onClick={() => setPaused(!paused)} className="rounded-md bg-black/50 px-3 py-1.5 text-[13px] hover:bg-black/70">{paused ? 'Play' : 'Pause'}</button>
        <button type="button" onClick={toggleFullscreen} className="rounded-md bg-black/50 px-3 py-1.5 text-[13px] hover:bg-black/70">Full screen (F)</button>
      </div>
    </div>
  );
}

function Slide({ item, visible, onVideoEnd, paused }: { item: SlideItem | null; visible: boolean; onVideoEnd: () => void; paused: boolean }) {
  const video = useRef<HTMLVideoElement>(null);
  useEffect(() => {
    const v = video.current;
    if (!v) return;
    if (visible && !paused) { v.currentTime = 0; v.play().catch(() => {}); } else v.pause();
  }, [visible, paused, item?.media_uid]);
  if (!item) return null;
  const isVideo = item.media_type === MediaType.VIDEO && item.file_url;
  return (
    <div className="absolute inset-0 transition-opacity duration-[1100ms] ease-out" style={{ opacity: visible ? 1 : 0 }} aria-hidden={!visible}>
      <img src={item.display_url} alt="" className="absolute inset-0 h-full w-full scale-110 object-cover opacity-50 blur-2xl" />
      {isVideo ? (
        <video ref={video} src={item.file_url!} poster={item.display_url} muted playsInline onEnded={onVideoEnd}
          className="absolute inset-0 h-full w-full object-contain" />
      ) : (
        <img key={item.media_uid + String(visible)} src={item.display_url} alt={item.caption ?? ''}
          className={`absolute inset-0 h-full w-full object-contain ${visible ? 'kenburns' : ''}`} />
      )}
    </div>
  );
}

function QrCard({ feed, big }: { feed: SlideshowFeed; big?: boolean }) {
  return (
    <div className={`flex items-center gap-4 rounded-2xl bg-white text-ink shadow-2xl ${big ? 'flex-col p-8' : 'p-4'}`}>
      <img src={feed.event.qr_url} alt="QR code to share photos" className={big ? 'h-[28vh] w-[28vh]' : 'h-[13vh] w-[13vh] min-h-[96px] min-w-[96px]'} />
      <div className={big ? 'text-center' : ''}>
        <p className={`font-display font-extrabold leading-tight ${big ? 'text-[2.4vw]' : 'text-[clamp(15px,1.4vw,26px)]'}`}>Scan to add<br className={big ? 'hidden' : ''} /> your photos</p>
        <p className={`mt-1 text-ink-soft ${big ? 'text-[1.3vw]' : 'text-[clamp(11px,0.9vw,16px)]'}`}>or enter code {feed.event.event_code}</p>
      </div>
    </div>
  );
}
