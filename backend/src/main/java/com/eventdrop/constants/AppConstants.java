package com.eventdrop.constants;

/** Enum values mirrored in frontend/src/types/enums.ts and stored as VARCHAR in PostgreSQL. */
public final class AppConstants {
    private AppConstants() {}

    public static final String API_VERSION = "v1";
    public static final String GUEST_TOKEN_HEADER = "X-Guest-Token";
    public static final String API_KEY_HEADER = "X-API-Key";

    public enum Role { ADMIN, HOST }

    public enum UserStatus { ACTIVE, INACTIVE, SUSPENDED }

    public enum GeneralStatus { ACTIVE, INACTIVE }

    public enum EventStatus { DRAFT, ACTIVE, CLOSED, ARCHIVED }

    /** Whether guests must identify themselves before uploading. */
    public enum IdentificationStatus { ACTIVE, INACTIVE }

    /** Fields a guest may be asked for when identification is ACTIVE. */
    public enum IdentificationField { NAME, EMAIL, PHONE }

    public enum VerificationMethod { NONE, EMAIL_OTP, SMS_OTP }

    public enum ModerationMode { AUTO_APPROVE, MANUAL }

    public enum ModerationStatus { PENDING, APPROVED, REJECTED }

    /** HOST_ONLY: nobody but the host. GUESTS: guests who joined. PUBLIC: anyone with the event link. */
    public enum GalleryVisibility { HOST_ONLY, GUESTS, PUBLIC }

    public enum MediaType { IMAGE, VIDEO }

    public enum MediaStatus { ACTIVE, DELETED }

    public enum UploadStatus { INITIATED, COMPLETED, ABORTED, FAILED }

    public enum SyncStatus { LOCAL, PENDING, SYNCED, FAILED }

    public enum StorageProvider { LOCAL, GOOGLE_DRIVE, ONEDRIVE, DROPBOX }

    public enum GuestStatus { PENDING_VERIFICATION, ACTIVE, BLOCKED }

    public enum OtpChannel { EMAIL, SMS }

    public enum WebhookStatus { PENDING, DELIVERED, FAILED }

    public enum WebhookEvent {
        EVENT_CREATED("event.created"),
        EVENT_UPDATED("event.updated"),
        EVENT_STATUS_CHANGED("event.status_changed"),
        GUEST_JOINED("guest.joined"),
        MEDIA_UPLOADED("media.uploaded"),
        MEDIA_APPROVED("media.approved"),
        MEDIA_REJECTED("media.rejected"),
        MEDIA_DELETED("media.deleted"),
        MEDIA_SYNCED("media.synced"),
        MEDIA_TAGGED("media.tagged");

        public final String code;
        WebhookEvent(String code) { this.code = code; }
    }

    public enum PrincipalType { USER, TENANT }
}
