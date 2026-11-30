import {
  AccountState, EventStatus, GalleryVisibility, IdentificationField, IdentificationStatus, MediaType,
  ModerationMode, ModerationStatus, Role, SyncStatus, UserStatus, VerificationMethod,
} from './enums';

export interface Page<T> { items: T[]; total: number; page: number; size: number; }

export interface Plan {
  id: number; code: string; name: string; description: string | null;
  max_events: number | null; max_storage_bytes: number | null; max_file_size_bytes: number | null;
  max_guests_per_event: number | null; allow_video: boolean; allow_cloud_storage: boolean;
  status: string; users?: number;
}

export interface User {
  id: number; tenant_id: number | null; tenant_name: string | null; external_ref: string | null;
  full_name: string; email: string; phone_no: number | null; role: Role; status: UserStatus;
  plan_id: number | null; plan_code: string | null; plan_name: string | null;
  account_valid_from: string | null; account_valid_until: string | null; last_login_at: string | null;
  account_state: AccountState; date_created: string;
  usage?: { events: number; storage_bytes: number }; plan?: Plan | null;
}

export interface EventSettings {
  guest_identification_status: IdentificationStatus;
  guest_identification_fields: IdentificationField[];
  guest_verification_method: VerificationMethod;
  has_access_pin: boolean;
  moderation_mode: ModerationMode;
  gallery_visibility: GalleryVisibility;
  gallery_available_from: string | null;
  show_uploader_names: boolean;
  allow_guest_download: boolean;
  allow_guest_delete_own: boolean;
  allow_captions: boolean;
  allowed_media_types: MediaType[];
  max_file_size_bytes: number | null;
  max_video_duration_seconds: number | null;
  max_files_per_guest: number | null;
  max_bytes_per_guest: number | null;
  max_total_files: number | null;
  max_total_bytes: number | null;
  max_guests: number | null;
  upload_opens_at: string | null;
  upload_closes_at: string | null;
  reject_duplicates: boolean;
  storage_connection_id: number | null;
  slideshow_interval_seconds: number;
  slideshow_show_qr: boolean;
  slideshow_include_videos: boolean;
  slideshow_show_captions: boolean;
  ai_tagging_enabled: boolean;
  ai_hold_flagged: boolean;
  face_search_enabled: boolean;
}

export interface EventStats {
  media: number; images: number; videos: number; pending: number; approved: number; rejected: number;
  sync_failed: number; sync_pending: number; total_bytes: number; guests: number; guests_with_uploads: number;
}

export interface EventSummary {
  id: number; user_id: number; tenant_id: number | null; external_ref: string | null; event_code: string;
  upload_token: string; title: string; venue: string | null; starts_at: string | null; ends_at: string | null;
  theme_color: string; status: EventStatus; date_created: string; owner_name: string; owner_email: string;
  media_count: number; pending_count: number; guest_count: number; total_bytes: number;
  upload_url: string; cover_url: string | null;
}

export interface EventDetail extends Omit<EventSummary, 'owner_name' | 'owner_email' | 'media_count' | 'pending_count' | 'guest_count' | 'total_bytes' | 'upload_url' | 'cover_url'> {
  description: string | null; welcome_message: string | null;
  settings: EventSettings;
  effective_limits: {
    max_file_size_bytes: number; allowed_media_types: MediaType[]; max_guests: number | null;
    plan_max_file_size_bytes: number | null; plan_allow_video: boolean; plan_allow_cloud_storage: boolean;
    global_max_file_size_bytes: number;
  };
  owner: { id: number; full_name: string; email: string; account_state: AccountState; account_valid_until: string | null };
  storage: { provider: string; id?: number; display_name?: string; account_label?: string; status?: string };
  accepting_uploads: boolean; not_accepting_reason: string | null;
  links: { upload_url: string; embed_url: string; embed_html: string; slideshow_url: string };
  features: { ai_tagging_available: boolean; ai_tagging_note: string | null; face_search_available: boolean; face_search_note: string | null };
  stats: EventStats;
}

export interface Media {
  media_uid: string; media_type: MediaType; mime_type: string; size_bytes: number;
  width: number | null; height: number | null; duration_seconds: number | null; caption: string | null;
  moderation_status: ModerationStatus; date_created: string;
  thumb_url: string | null; display_url: string; file_url: string; download_url: string | null;
  uploader_name?: string | null; is_mine?: boolean;
  tags?: string[]; ai_description?: string | null; similarity?: number;
  ai_status?: 'NONE' | 'PENDING' | 'DONE' | 'SKIPPED' | 'FAILED'; ai_flagged?: boolean; ai_flag_reason?: string | null; face_count?: number | null;
  id?: number; original_filename?: string;
  guest?: { guest_uid: string; display_name: string | null; email: string | null; phone_no: number | null };
  storage_provider?: string; sync_status?: SyncStatus; sync_error?: string | null; has_local_copy?: boolean;
}

export interface Guest {
  id: number; guest_uid: string; display_name: string | null; email: string | null; phone_no: number | null;
  is_verified: boolean; status: 'ACTIVE' | 'BLOCKED' | 'PENDING_VERIFICATION'; last_seen_at: string | null;
  date_created: string; media_count: number; total_bytes: number;
}

export interface StorageProviderInfo { code: string; name: string; enabled: boolean; note?: string }

export interface StorageConnection {
  id: number; provider: string; display_name: string; account_label: string | null; status: string;
  last_error: string | null; date_created: string; events_using: number; synced_files: number;
}

export interface Tenant {
  id: number; code: string; name: string; contact_email: string | null; webhook_url: string | null;
  webhook_events: string; status: string; has_webhook_secret: boolean; users: number; events: number;
  active_keys: number; date_created: string;
}

export interface ApiKey {
  id: number; tenant_id: number; name: string; key_prefix: string; status: string;
  expires_at: string | null; last_used_at: string | null; date_created: string; api_key?: string;
}

export interface WebhookDelivery {
  id: number; delivery_uid: string; tenant_id: number; event_type: string; payload: unknown;
  status: string; attempts: number; next_attempt_at: string; response_code: number | null;
  last_error: string | null; date_created: string;
}

export interface PublicEvent {
  event_code: string; title: string; description: string | null; venue: string | null;
  starts_at: string | null; ends_at: string | null; welcome_message: string | null; theme_color: string;
  host_name: string;
  identification: { status: IdentificationStatus; fields: IdentificationField[]; verification_method: VerificationMethod };
  requires_pin: boolean;
  limits: {
    max_file_size_bytes: number; allowed_media_types: MediaType[]; max_video_duration_seconds: number | null;
    max_files_per_guest: number | null; max_bytes_per_guest: number | null; chunk_size: number;
  };
  allow_captions: boolean; allow_guest_delete_own: boolean; allow_guest_download: boolean;
  moderation_mode: ModerationMode; upload_opens_at: string | null; upload_closes_at: string | null;
  accepting_uploads: boolean; not_accepting_reason: string | null;
  gallery: { visibility: GalleryVisibility; available_from: string | null; open: boolean };
  face_search: boolean;
  ai_tags: boolean;
  guest: GuestSession | null;
}

export interface TagCount { tag: string; count: number }

export interface SlideItem {
  id: number; media_uid: string; media_type: MediaType; display_url: string; file_url: string | null;
  duration_seconds: number | null; caption: string | null; uploader_name: string | null; date_created: string;
}

export interface SlideshowFeed {
  event: { title: string; venue: string | null; event_code: string; theme_color: string; upload_url: string; qr_url: string; accepting_uploads: boolean };
  settings: { interval_seconds: number; show_qr: boolean; include_videos: boolean; show_names: boolean; show_captions: boolean };
  items: SlideItem[]; cursor: number; total: number;
}

export interface GuestSession {
  guest_uid: string; display_name: string | null; is_verified: boolean; status: string;
  uploaded_files: number; uploaded_bytes: number; remaining_files: number | null; remaining_bytes: number | null;
}
