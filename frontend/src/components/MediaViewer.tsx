import { useEffect } from 'react';
import { Media } from '../types/models';
import { MediaType } from '../types/enums';
import { bytes, dateTime, duration } from '../utils/format';

export function MediaThumb({ m, className = '' }: { m: Media; className?: string }) {
  return (
    <div className={`relative overflow-hidden bg-paper-sunk ${className}`}>
      {m.thumb_url
        ? <img src={m.thumb_url} alt={m.caption ?? ''} loading="lazy" className="h-full w-full object-cover" />
        : <div className="flex h-full w-full items-center justify-center text-[12px] text-ink-faint">{m.media_type === MediaType.VIDEO ? 'Video' : 'Photo'}</div>}
      {m.media_type === MediaType.VIDEO && (
        <span className="absolute bottom-1 right-1 rounded bg-ink/80 px-1.5 py-0.5 text-[11px] font-semibold text-white">
          ▶ {duration(m.duration_seconds)}
        </span>
      )}
    </div>
  );
}

/** Full-screen viewer with keyboard navigation. */
export function Lightbox({ items, index, onClose, onIndex, actions }:
  { items: Media[]; index: number; onClose: () => void; onIndex: (i: number) => void; actions?: (m: Media) => React.ReactNode }) {
  const m = items[index];
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
      if (e.key === 'ArrowRight' && index < items.length - 1) onIndex(index + 1);
      if (e.key === 'ArrowLeft' && index > 0) onIndex(index - 1);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [index, items.length, onClose, onIndex]);
  if (!m) return null;

  return (
    <div className="fixed inset-0 z-40 flex flex-col bg-[#0d0c18]/95 text-white" role="dialog" aria-modal aria-label="Media viewer">
      <div className="flex items-center justify-between gap-3 px-4 py-3 text-[14px]">
        <span className="text-white/70">{index + 1} of {items.length}</span>
        <div className="flex items-center gap-2">
          {actions?.(m)}
          {m.download_url && <a href={m.download_url} className="rounded-md bg-white/10 px-3 py-1.5 hover:bg-white/20">Download</a>}
          <button type="button" onClick={onClose} className="rounded-md bg-white/10 px-3 py-1.5 hover:bg-white/20">Close</button>
        </div>
      </div>
      <div className="relative flex min-h-0 flex-1 items-center justify-center px-2">
        {m.media_type === MediaType.VIDEO
          ? <video key={m.media_uid} src={m.file_url} poster={m.thumb_url ?? undefined} controls playsInline className="max-h-full max-w-full" />
          : <img key={m.media_uid} src={m.display_url ?? m.file_url} alt={m.caption ?? ''} className="max-h-full max-w-full object-contain" />}
        {index > 0 && <button type="button" aria-label="Previous" onClick={() => onIndex(index - 1)} className="absolute left-2 top-1/2 -translate-y-1/2 rounded-full bg-white/10 px-3 py-2 text-xl hover:bg-white/20">‹</button>}
        {index < items.length - 1 && <button type="button" aria-label="Next" onClick={() => onIndex(index + 1)} className="absolute right-2 top-1/2 -translate-y-1/2 rounded-full bg-white/10 px-3 py-2 text-xl hover:bg-white/20">›</button>}
      </div>
      <div className="px-4 py-3 text-[14px] text-white/80">
        {m.caption && <p className="text-white">{m.caption}</p>}
        {m.ai_description && !m.caption && <p className="text-white/90">{m.ai_description}</p>}
        {m.tags && m.tags.length > 0 && (
          <p className="my-1 flex flex-wrap gap-1.5">{m.tags.map((t) => <span key={t} className="rounded-full bg-white/10 px-2 py-0.5 text-[12.5px]">{t}</span>)}</p>
        )}
        <p className="text-white/60">
          {m.uploader_name ? `${m.uploader_name}, ` : ''}{dateTime(m.date_created)}{m.size_bytes ? `, ${bytes(m.size_bytes)}` : ''}
        </p>
      </div>
    </div>
  );
}
