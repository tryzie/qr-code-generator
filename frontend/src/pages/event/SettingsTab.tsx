import { ReactNode, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, Choice, ErrorNote, Field, Toggle, useToast } from '../../components/ui';
import { updateEvent, updateSettings } from '../../services/eventService';
import { listConnections } from '../../services/storageService';
import { EventDetail, EventSettings, StorageConnection } from '../../types/models';
import { GalleryVisibility, IdentificationField, IdentificationStatus, MediaType, ModerationMode, VerificationMethod } from '../../types/enums';
import { bytes, fromLocalInput, fromMB, numOrNull, toLocalInput, toMB } from '../../utils/format';
import { useAuth } from '../../hooks/useAuth';

function Section({ title, intro, children }: { title: string; intro?: string; children: ReactNode }) {
  return (
    <section className="grid gap-4 border-t border-line py-7 first:border-t-0 first:pt-0 lg:grid-cols-[240px_1fr] lg:gap-10">
      <div><h2 className="text-lg font-bold">{title}</h2>{intro && <p className="mt-1 text-[14px] text-ink-soft">{intro}</p>}</div>
      <div className="space-y-4">{children}</div>
    </section>
  );
}

const FIELD_LABEL: Record<IdentificationField, string> = { NAME: 'Name', EMAIL: 'Email', PHONE: 'Phone number' };

export default function SettingsTab({ ev, onChange }: { ev: EventDetail; onChange: (e: EventDetail) => void }) {
  const toast = useToast();
  const { user } = useAuth();
  const [d, setD] = useState({
    title: ev.title, venue: ev.venue ?? '', description: ev.description ?? '', welcome_message: ev.welcome_message ?? '',
    starts_at: toLocalInput(ev.starts_at), ends_at: toLocalInput(ev.ends_at), theme_color: ev.theme_color,
  });
  const [s, setS] = useState<EventSettings>(ev.settings);
  const [lim, setLim] = useState({
    max_file_size_mb: toMB(ev.settings.max_file_size_bytes), max_video_duration_seconds: String(ev.settings.max_video_duration_seconds ?? ''),
    max_files_per_guest: String(ev.settings.max_files_per_guest ?? ''), max_mb_per_guest: toMB(ev.settings.max_bytes_per_guest),
    max_total_files: String(ev.settings.max_total_files ?? ''), max_total_mb: toMB(ev.settings.max_total_bytes),
    max_guests: String(ev.settings.max_guests ?? ''),
    upload_opens_at: toLocalInput(ev.settings.upload_opens_at), upload_closes_at: toLocalInput(ev.settings.upload_closes_at),
    gallery_available_from: toLocalInput(ev.settings.gallery_available_from),
    slideshow_interval_seconds: String(ev.settings.slideshow_interval_seconds ?? 8),
  });
  const [pin, setPin] = useState('');
  const [conns, setConns] = useState<StorageConnection[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => { listConnections().then(setConns).catch(() => setConns([])); }, []);

  const set = <K extends keyof EventSettings>(k: K, v: EventSettings[K]) => setS((cur) => ({ ...cur, [k]: v }));
  const toggleIn = <T,>(list: T[], v: T) => (list.includes(v) ? list.filter((x) => x !== v) : [...list, v]);
  const limits = ev.effective_limits;
  const identActive = s.guest_identification_status === IdentificationStatus.ACTIVE;
  const ownsEvent = user?.id === ev.owner.id;

  const save = async () => {
    setBusy(true); setError(null);
    try {
      const settings: Record<string, unknown> = {
        guest_identification_status: s.guest_identification_status,
        guest_identification_fields: s.guest_identification_fields,
        guest_verification_method: identActive ? s.guest_verification_method : VerificationMethod.NONE,
        moderation_mode: s.moderation_mode, gallery_visibility: s.gallery_visibility,
        gallery_available_from: fromLocalInput(lim.gallery_available_from),
        show_uploader_names: s.show_uploader_names, allow_guest_download: s.allow_guest_download,
        allow_guest_delete_own: s.allow_guest_delete_own, allow_captions: s.allow_captions, reject_duplicates: s.reject_duplicates,
        allowed_media_types: s.allowed_media_types,
        max_file_size_bytes: fromMB(lim.max_file_size_mb), max_video_duration_seconds: numOrNull(lim.max_video_duration_seconds),
        max_files_per_guest: numOrNull(lim.max_files_per_guest), max_bytes_per_guest: fromMB(lim.max_mb_per_guest),
        max_total_files: numOrNull(lim.max_total_files), max_total_bytes: fromMB(lim.max_total_mb), max_guests: numOrNull(lim.max_guests),
        upload_opens_at: fromLocalInput(lim.upload_opens_at), upload_closes_at: fromLocalInput(lim.upload_closes_at),
        slideshow_interval_seconds: numOrNull(lim.slideshow_interval_seconds) ?? 8,
        slideshow_show_qr: s.slideshow_show_qr, slideshow_include_videos: s.slideshow_include_videos,
        slideshow_show_captions: s.slideshow_show_captions, ai_hold_flagged: s.ai_hold_flagged,
      };
      if (s.ai_tagging_enabled !== ev.settings.ai_tagging_enabled) settings.ai_tagging_enabled = s.ai_tagging_enabled;
      if (s.face_search_enabled !== ev.settings.face_search_enabled) settings.face_search_enabled = s.face_search_enabled;
      if (ownsEvent) settings.storage_connection_id = s.storage_connection_id;
      if (pin.trim()) settings.access_pin = pin.trim();
      const updated = await updateEvent(ev.id, {
        title: d.title, venue: d.venue || null, description: d.description || null, welcome_message: d.welcome_message || null,
        starts_at: fromLocalInput(d.starts_at), ends_at: fromLocalInput(d.ends_at), theme_color: d.theme_color, settings,
      });
      onChange(updated); setS(updated.settings); setPin('');
      toast('Settings saved');
    } catch (e) { setError((e as Error).message); window.scrollTo({ top: document.body.scrollHeight, behavior: 'smooth' }); }
    finally { setBusy(false); }
  };

  const removePin = async () => {
    try { const u = await updateSettings(ev.id, { access_pin: '' }); onChange(u); setS(u.settings); toast('PIN removed'); }
    catch (e) { toast((e as Error).message, 'error'); }
  };

  const num = (k: keyof typeof lim, label: string, hint: string, unit?: string) => (
    <Field label={label} hint={hint}>
      <div className="flex items-center gap-2">
        <input className="input" inputMode="decimal" value={lim[k]} placeholder="No limit" onChange={(e) => setLim({ ...lim, [k]: e.target.value.replace(/[^0-9.]/g, '') })} />
        {unit && <span className="text-ink-soft">{unit}</span>}
      </div>
    </Field>
  );

  return (
    <div className="pb-24">
      <Section title="Event details" intro="Shown at the top of the guest upload page.">
        <Field label="Name"><input className="input" value={d.title} onChange={(e) => setD({ ...d, title: e.target.value })} /></Field>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Venue"><input className="input" value={d.venue} onChange={(e) => setD({ ...d, venue: e.target.value })} /></Field>
          <Field label="Colour" hint="Used for buttons on the guest page and the poster.">
            <div className="flex gap-2"><input type="color" className="h-10 w-12 rounded border border-line" value={d.theme_color} onChange={(e) => setD({ ...d, theme_color: e.target.value })} aria-label="Pick colour" />
              <input className="input" value={d.theme_color} onChange={(e) => setD({ ...d, theme_color: e.target.value })} /></div>
          </Field>
          <Field label="Starts"><input className="input" type="datetime-local" value={d.starts_at} onChange={(e) => setD({ ...d, starts_at: e.target.value })} /></Field>
          <Field label="Ends"><input className="input" type="datetime-local" value={d.ends_at} onChange={(e) => setD({ ...d, ends_at: e.target.value })} /></Field>
        </div>
        <Field label="Message to guests" hint="For example: “Share your favourite moments from today!”">
          <textarea className="input h-20" value={d.welcome_message} onChange={(e) => setD({ ...d, welcome_message: e.target.value })} />
        </Field>
      </Section>

      <Section title="Who can upload" intro="Decide whether guests have to tell you who they are before uploading.">
        <Choice name="Guest details" value={s.guest_identification_status} onChange={(v) => set('guest_identification_status', v)} options={[
          { value: IdentificationStatus.INACTIVE, label: 'Anyone with the QR code', hint: 'No details asked. Fastest for guests.' },
          { value: IdentificationStatus.ACTIVE, label: 'Ask for details', hint: 'Guests enter the details you choose below.' },
        ]} />
        {identActive && (
          <>
            <div>
              <p className="mb-1 text-[13px] font-semibold">Details to ask for</p>
              <div className="flex flex-wrap gap-4">
                {Object.values(IdentificationField).map((f) => (
                  <label key={f} className="flex items-center gap-2">
                    <input type="checkbox" className="h-4 w-4 accent-[#0F6E68]" checked={s.guest_identification_fields.includes(f)}
                      onChange={() => set('guest_identification_fields', toggleIn(s.guest_identification_fields, f))} />{FIELD_LABEL[f]}
                  </label>
                ))}
              </div>
            </div>
            <div>
              <p className="mb-1 text-[13px] font-semibold">Confirm it's really them</p>
              <Choice name="Verification" value={s.guest_verification_method} onChange={(v) => set('guest_verification_method', v)} options={[
                { value: VerificationMethod.NONE, label: 'No code', hint: 'Trust what guests type.' },
                { value: VerificationMethod.EMAIL_OTP, label: 'Code by email', hint: 'Needs the Email detail.', disabled: !s.guest_identification_fields.includes(IdentificationField.EMAIL) },
                { value: VerificationMethod.SMS_OTP, label: 'Code by SMS', hint: 'Needs the Phone detail.', disabled: !s.guest_identification_fields.includes(IdentificationField.PHONE) },
              ]} />
            </div>
          </>
        )}
        <Field label="Event PIN" hint={s.has_access_pin ? 'A PIN is set. Guests must enter it before uploading. Type a new one to replace it.' : 'Optional. Print it next to the QR code so only people in the room can upload.'}>
          <div className="flex gap-2">
            <input className="input max-w-[200px]" value={pin} onChange={(e) => setPin(e.target.value)} placeholder={s.has_access_pin ? '••••' : 'e.g. 2468'} />
            {s.has_access_pin && <Button variant="ghost" onClick={removePin}>Remove PIN</Button>}
          </div>
        </Field>
        {num('max_guests', 'Maximum guests', limits.max_guests && !lim.max_guests ? `Your plan allows up to ${limits.max_guests}.` : 'Leave empty for no limit.')}
      </Section>

      <Section title="Review and gallery" intro="Choose whether you check uploads first, and who can see them.">
        <Choice name="Review" value={s.moderation_mode} onChange={(v) => set('moderation_mode', v)} options={[
          { value: ModerationMode.AUTO_APPROVE, label: 'Publish straight away', hint: 'Uploads go into the gallery immediately.' },
          { value: ModerationMode.MANUAL, label: 'I approve each one', hint: 'Uploads wait in Uploads until you approve them.' },
        ]} />
        <div>
          <p className="mb-1 text-[13px] font-semibold">Who can see the gallery</p>
          <Choice name="Gallery" value={s.gallery_visibility} onChange={(v) => set('gallery_visibility', v)} options={[
            { value: GalleryVisibility.HOST_ONLY, label: 'Only me', hint: 'Guests only see their own uploads.' },
            { value: GalleryVisibility.GUESTS, label: 'Guests', hint: 'Anyone who joined the event.' },
            { value: GalleryVisibility.PUBLIC, label: 'Anyone with the link', hint: 'No need to join to look.' },
          ]} />
        </div>
        {s.gallery_visibility !== GalleryVisibility.HOST_ONLY && (
          <Field label="Open the gallery from" hint="Keep it a surprise until the event ends, for example. Leave empty to open it now.">
            <input className="input max-w-xs" type="datetime-local" value={lim.gallery_available_from} onChange={(e) => setLim({ ...lim, gallery_available_from: e.target.value })} />
          </Field>
        )}
        <div className="grid gap-1 sm:grid-cols-2">
          <Toggle checked={s.show_uploader_names} onChange={(v) => set('show_uploader_names', v)} label="Show who uploaded each item" />
          <Toggle checked={s.allow_guest_download} onChange={(v) => set('allow_guest_download', v)} label="Let guests download originals" />
          <Toggle checked={s.allow_guest_delete_own} onChange={(v) => set('allow_guest_delete_own', v)} label="Let guests delete their own uploads" />
          <Toggle checked={s.allow_captions} onChange={(v) => set('allow_captions', v)} label="Let guests add a caption" />
        </div>
      </Section>

      <Section title="Limits" intro="Leave a box empty for no limit. Your plan and the server set the upper bounds.">
        <div>
          <p className="mb-1 text-[13px] font-semibold">Accept</p>
          <div className="flex gap-5">
            {Object.values(MediaType).map((t) => (
              <label key={t} className={`flex items-center gap-2 ${t === MediaType.VIDEO && !limits.plan_allow_video ? 'opacity-50' : ''}`}>
                <input type="checkbox" className="h-4 w-4 accent-[#0F6E68]" disabled={t === MediaType.VIDEO && !limits.plan_allow_video}
                  checked={s.allowed_media_types.includes(t)} onChange={() => set('allowed_media_types', toggleIn(s.allowed_media_types, t))} />
                {t === MediaType.IMAGE ? 'Photos' : 'Videos'}{t === MediaType.VIDEO && !limits.plan_allow_video && ' (not in your plan)'}
              </label>
            ))}
          </div>
        </div>
        <div className="grid gap-4 sm:grid-cols-2">
          {num('max_file_size_mb', 'Largest file', `Up to ${bytes(Math.min(limits.global_max_file_size_bytes, limits.plan_max_file_size_bytes ?? Infinity))}.`, 'MB')}
          {num('max_video_duration_seconds', 'Longest video', 'In seconds. 180 = 3 minutes.', 'sec')}
          {num('max_files_per_guest', 'Uploads per guest', 'Number of files each guest can send.')}
          {num('max_mb_per_guest', 'Space per guest', 'Total size each guest can send.', 'MB')}
          {num('max_total_files', 'Uploads for the whole event', 'Stop accepting after this many files.')}
          {num('max_total_mb', 'Space for the whole event', '1024 MB = 1 GB.', 'MB')}
        </div>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Accept uploads from" hint="Empty: as soon as the event is open."><input className="input" type="datetime-local" value={lim.upload_opens_at} onChange={(e) => setLim({ ...lim, upload_opens_at: e.target.value })} /></Field>
          <Field label="Stop accepting uploads at" hint="Empty: until you close the event."><input className="input" type="datetime-local" value={lim.upload_closes_at} onChange={(e) => setLim({ ...lim, upload_closes_at: e.target.value })} /></Field>
        </div>
        <Toggle checked={s.reject_duplicates} onChange={(v) => set('reject_duplicates', v)} label="Skip duplicates" hint="If the exact same file was already uploaded, it isn't stored twice." />
      </Section>

      <Section title="Slideshow" intro="For the screen at the venue. Only approved uploads are shown.">
        <div className="max-w-xs">
          <Field label="Seconds per photo" hint="Between 3 and 120. Videos play to the end (up to 30 seconds).">
            <input className="input" inputMode="numeric" value={lim.slideshow_interval_seconds}
              onChange={(e) => setLim({ ...lim, slideshow_interval_seconds: e.target.value.replace(/[^0-9]/g, '') })} />
          </Field>
        </div>
        <div className="grid gap-1 sm:grid-cols-2">
          <Toggle checked={s.slideshow_show_qr} onChange={(v) => set('slideshow_show_qr', v)} label="Show the QR code on screen" hint="Invites more guests to share while uploads are open." />
          <Toggle checked={s.slideshow_include_videos} onChange={(v) => set('slideshow_include_videos', v)} label="Include videos" hint="Played without sound." />
          <Toggle checked={s.slideshow_show_captions} onChange={(v) => set('slideshow_show_captions', v)} label="Show captions" />
        </div>
        <p className="text-[13px] text-ink-soft">Names appear on screen when “Show who uploaded each item” is on.</p>
      </Section>

      <Section title="Smart features" intro="Optional. Both work in the background after each upload.">
        <div>
          <Toggle checked={s.ai_tagging_enabled} disabled={!ev.features.ai_tagging_available && !s.ai_tagging_enabled}
            onChange={(v) => set('ai_tagging_enabled', v)} label="Describe and tag uploads with AI"
            hint={ev.features.ai_tagging_available
              ? 'Adds searchable tags like “first dance” or “cake” and a short description. Existing uploads are tagged too.'
              : ev.features.ai_tagging_note} />
          {s.ai_tagging_enabled && (
            <div className="ml-12">
              <Toggle checked={s.ai_hold_flagged} onChange={(v) => set('ai_hold_flagged', v)} label="Hold uploads the AI flags as unsuitable"
                hint="They wait in Uploads for you to review, even when uploads publish straight away." />
            </div>
          )}
        </div>
        <div>
          <Toggle checked={s.face_search_enabled} disabled={!ev.features.face_search_available && !s.face_search_enabled}
            onChange={(v) => set('face_search_enabled', v)} label="Let guests find photos of themselves"
            hint={ev.features.face_search_available
              ? 'Guests take a selfie and see the gallery photos they appear in. Selfies are not stored.'
              : ev.features.face_search_note} />
          {s.face_search_enabled && (
            <p className="ml-12 mt-1 rounded-md bg-safelight-tint px-3 py-2 text-[13px] text-safelight-ink">
              Faces in uploads are turned into face prints, which are biometric data. Tell guests before the event (for example on the poster).
              Switching this off deletes every face print for this event. Guests only see photos the gallery already shows them.
            </p>
          )}
        </div>
      </Section>

      <Section title="Where files are kept" intro="Files are always kept on this server. You can also have them copied into your own cloud drive.">
        {!limits.plan_allow_cloud_storage ? <p className="text-ink-soft">Cloud drive copies aren't included in this account's plan.</p> : !ownsEvent ? (
          <p className="text-ink-soft">Currently: {ev.storage.provider === 'LOCAL' ? 'this server only' : `${ev.storage.display_name} (${ev.storage.account_label})`}. Only {ev.owner.full_name} can change this.</p>
        ) : (
          <>
            <select className="input max-w-md" value={s.storage_connection_id ?? ''} onChange={(e) => set('storage_connection_id', e.target.value ? Number(e.target.value) : null)} aria-label="Cloud drive">
              <option value="">This server only</option>
              {conns.filter((c) => c.status === 'ACTIVE').map((c) => <option key={c.id} value={c.id}>{c.display_name}: {c.account_label}</option>)}
            </select>
            <p className="text-[13px] text-ink-soft">New uploads are copied automatically. <Link className="link" to="/storage">Connect Google Drive, OneDrive or Dropbox</Link>.</p>
          </>
        )}
      </Section>

      <div className="fixed inset-x-0 bottom-0 z-20 border-t border-line bg-paper-raised/95 backdrop-blur lg:left-60">
        <div className="mx-auto flex max-w-6xl items-center gap-3 px-4 py-3 sm:px-8">
          <div className="flex-1"><ErrorNote message={error} /></div>
          <Button variant="primary" busy={busy} onClick={save}>Save settings</Button>
        </div>
      </div>
    </div>
  );
}
