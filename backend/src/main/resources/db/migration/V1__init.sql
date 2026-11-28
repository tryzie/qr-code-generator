-- ============================================================
--  EventDrop schema v1
-- ============================================================

CREATE OR REPLACE FUNCTION fn_set_date_updated()
RETURNS TRIGGER AS $$
BEGIN
    NEW.date_updated = NOW();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- ============================================================
--  like_plans : limits a host account is allowed
-- ============================================================
CREATE TABLE like_plans (
    id                      BIGSERIAL     PRIMARY KEY,
    code                    VARCHAR(50)   NOT NULL UNIQUE,
    name                    VARCHAR(100)  NOT NULL,
    description             TEXT,
    max_events              INT,                       -- NULL = unlimited
    max_storage_bytes       BIGINT,                    -- NULL = unlimited (across all the host's events)
    max_file_size_bytes     BIGINT,                    -- NULL = global limit
    max_guests_per_event    INT,
    allow_video             BOOLEAN       NOT NULL DEFAULT TRUE,
    allow_cloud_storage     BOOLEAN       NOT NULL DEFAULT TRUE,
    status                  VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW()
);
CREATE TRIGGER trg_plans_date_updated BEFORE UPDATE ON like_plans
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

INSERT INTO like_plans (code, name, description, max_events, max_storage_bytes, max_file_size_bytes, max_guests_per_event, allow_video, allow_cloud_storage)
VALUES ('FREE',      'Free',      'Starter plan',          3,    5368709120,   104857600,  200,  TRUE, FALSE),
       ('PRO',       'Pro',       'For regular organisers', 50,  107374182400, 1073741824, 2000, TRUE, TRUE),
       ('UNLIMITED', 'Unlimited', 'No plan limits',        NULL, NULL,         NULL,       NULL, TRUE, TRUE);

-- ============================================================
--  like_tenants : external platforms integrating via API keys
-- ============================================================
CREATE TABLE like_tenants (
    id                      BIGSERIAL     PRIMARY KEY,
    code                    VARCHAR(50)   NOT NULL UNIQUE,
    name                    VARCHAR(150)  NOT NULL,
    contact_email           VARCHAR(150),
    webhook_url             VARCHAR(500),
    webhook_secret_enc      TEXT,                      -- AES encrypted
    webhook_events          VARCHAR(500)  NOT NULL DEFAULT '*',
    status                  VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW()
);
CREATE TRIGGER trg_tenants_date_updated BEFORE UPDATE ON like_tenants
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

CREATE TABLE like_api_keys (
    id                      BIGSERIAL     PRIMARY KEY,
    tenant_id               BIGINT        NOT NULL,
    name                    VARCHAR(100)  NOT NULL,
    key_prefix              VARCHAR(20)   NOT NULL UNIQUE,
    key_hash                VARCHAR(64)   NOT NULL,
    status                  VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    expires_at              TIMESTAMP,
    last_used_at            TIMESTAMP,
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_api_keys_tenants FOREIGN KEY (tenant_id) REFERENCES like_tenants(id) ON DELETE CASCADE
);
CREATE INDEX idx_api_keys_tenant_id ON like_api_keys(tenant_id);
CREATE TRIGGER trg_api_keys_date_updated BEFORE UPDATE ON like_api_keys
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

-- ============================================================
--  like_users : admins and hosts (event owners)
-- ============================================================
CREATE TABLE like_users (
    id                      BIGSERIAL     PRIMARY KEY,
    tenant_id               BIGINT,
    external_ref            VARCHAR(100),             -- the tenant's own id for this user
    full_name               VARCHAR(150)  NOT NULL,
    email                   VARCHAR(150)  NOT NULL UNIQUE,
    phone_no                BIGINT,
    password_hash           VARCHAR(100),
    role                    VARCHAR(20)   NOT NULL DEFAULT 'HOST',
    status                  VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    plan_id                 BIGINT,
    account_valid_from      TIMESTAMP,
    account_valid_until     TIMESTAMP,                -- NULL = never expires
    last_login_at           TIMESTAMP,
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_users_tenants FOREIGN KEY (tenant_id) REFERENCES like_tenants(id),
    CONSTRAINT fk_users_plans   FOREIGN KEY (plan_id)   REFERENCES like_plans(id),
    CONSTRAINT uq_users_tenant_external_ref UNIQUE (tenant_id, external_ref)
);
CREATE INDEX idx_users_tenant_id ON like_users(tenant_id);
CREATE INDEX idx_users_status    ON like_users(status);
CREATE TRIGGER trg_users_date_updated BEFORE UPDATE ON like_users
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

-- ============================================================
--  like_storage_connections : a host's linked cloud drive
-- ============================================================
CREATE TABLE like_storage_connections (
    id                      BIGSERIAL     PRIMARY KEY,
    user_id                 BIGINT        NOT NULL,
    provider                VARCHAR(30)   NOT NULL,
    display_name            VARCHAR(150)  NOT NULL,
    account_label           VARCHAR(150),
    credentials_enc         TEXT          NOT NULL,   -- AES encrypted JSON (refresh token, ...)
    status                  VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    last_error              TEXT,
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_storage_connections_users FOREIGN KEY (user_id) REFERENCES like_users(id) ON DELETE CASCADE
);
CREATE INDEX idx_storage_connections_user_id ON like_storage_connections(user_id);
CREATE TRIGGER trg_storage_connections_date_updated BEFORE UPDATE ON like_storage_connections
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

CREATE TABLE like_oauth_states (
    id                      BIGSERIAL     PRIMARY KEY,
    state                   VARCHAR(64)   NOT NULL UNIQUE,
    user_id                 BIGINT        NOT NULL,
    provider                VARCHAR(30)   NOT NULL,
    return_url              VARCHAR(500),
    expires_at              TIMESTAMP     NOT NULL,
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_oauth_states_users FOREIGN KEY (user_id) REFERENCES like_users(id) ON DELETE CASCADE
);

-- ============================================================
--  like_events
-- ============================================================
CREATE TABLE like_events (
    id                      BIGSERIAL     PRIMARY KEY,
    user_id                 BIGINT        NOT NULL,
    tenant_id               BIGINT,
    external_ref            VARCHAR(100),
    event_code              VARCHAR(20)   NOT NULL UNIQUE,   -- short human code
    upload_token            VARCHAR(64)   NOT NULL UNIQUE,   -- encoded in the QR code
    title                   VARCHAR(200)  NOT NULL,
    description             TEXT,
    venue                   VARCHAR(200),
    starts_at               TIMESTAMP,
    ends_at                 TIMESTAMP,
    welcome_message         TEXT,
    theme_color             VARCHAR(20)   NOT NULL DEFAULT '#7c3aed',
    status                  VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_events_users   FOREIGN KEY (user_id)   REFERENCES like_users(id),
    CONSTRAINT fk_events_tenants FOREIGN KEY (tenant_id) REFERENCES like_tenants(id),
    CONSTRAINT uq_events_tenant_external_ref UNIQUE (tenant_id, external_ref)
);
CREATE INDEX idx_events_user_id   ON like_events(user_id);
CREATE INDEX idx_events_tenant_id ON like_events(tenant_id);
CREATE INDEX idx_events_status    ON like_events(status);
CREATE TRIGGER trg_events_date_updated BEFORE UPDATE ON like_events
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

-- ============================================================
--  like_event_settings : everything configurable per event
-- ============================================================
CREATE TABLE like_event_settings (
    id                              BIGSERIAL     PRIMARY KEY,
    event_id                        BIGINT        NOT NULL UNIQUE,
    -- guest identification
    guest_identification_status     VARCHAR(20)   NOT NULL DEFAULT 'INACTIVE',
    guest_identification_fields     VARCHAR(100)  NOT NULL DEFAULT 'NAME',
    guest_verification_method       VARCHAR(20)   NOT NULL DEFAULT 'NONE',
    access_pin_hash                 VARCHAR(100),
    -- moderation & visibility
    moderation_mode                 VARCHAR(20)   NOT NULL DEFAULT 'AUTO_APPROVE',
    gallery_visibility              VARCHAR(20)   NOT NULL DEFAULT 'HOST_ONLY',
    gallery_available_from          TIMESTAMP,
    show_uploader_names             BOOLEAN       NOT NULL DEFAULT TRUE,
    allow_guest_download            BOOLEAN       NOT NULL DEFAULT FALSE,
    allow_guest_delete_own          BOOLEAN       NOT NULL DEFAULT TRUE,
    allow_captions                  BOOLEAN       NOT NULL DEFAULT TRUE,
    -- limits
    allowed_media_types             VARCHAR(50)   NOT NULL DEFAULT 'IMAGE,VIDEO',
    max_file_size_bytes             BIGINT,
    max_video_duration_seconds      INT,
    max_files_per_guest             INT,
    max_bytes_per_guest             BIGINT,
    max_total_files                 INT,
    max_total_bytes                 BIGINT,
    max_guests                      INT,
    upload_opens_at                 TIMESTAMP,
    upload_closes_at                TIMESTAMP,
    reject_duplicates               BOOLEAN       NOT NULL DEFAULT TRUE,
    -- storage
    storage_connection_id           BIGINT,
    date_created                    TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated                    TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_event_settings_events FOREIGN KEY (event_id) REFERENCES like_events(id) ON DELETE CASCADE,
    CONSTRAINT fk_event_settings_storage_connections FOREIGN KEY (storage_connection_id)
        REFERENCES like_storage_connections(id) ON DELETE SET NULL
);
CREATE TRIGGER trg_event_settings_date_updated BEFORE UPDATE ON like_event_settings
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

-- ============================================================
--  like_guests
-- ============================================================
CREATE TABLE like_guests (
    id                      BIGSERIAL     PRIMARY KEY,
    event_id                BIGINT        NOT NULL,
    guest_uid               VARCHAR(40)   NOT NULL UNIQUE,
    token_hash              VARCHAR(64)   UNIQUE,
    display_name            VARCHAR(150),
    email                   VARCHAR(150),
    phone_no                BIGINT,
    is_verified             BOOLEAN       NOT NULL DEFAULT FALSE,
    status                  VARCHAR(30)   NOT NULL DEFAULT 'ACTIVE',
    ip_address              VARCHAR(64),
    user_agent              VARCHAR(500),
    last_seen_at            TIMESTAMP,
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_guests_events FOREIGN KEY (event_id) REFERENCES like_events(id) ON DELETE CASCADE
);
CREATE INDEX idx_guests_event_id ON like_guests(event_id);
CREATE INDEX idx_guests_email    ON like_guests(event_id, email);
CREATE INDEX idx_guests_phone_no ON like_guests(event_id, phone_no);
CREATE TRIGGER trg_guests_date_updated BEFORE UPDATE ON like_guests
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

CREATE TABLE like_otps (
    id                      BIGSERIAL     PRIMARY KEY,
    guest_id                BIGINT        NOT NULL,
    channel                 VARCHAR(10)   NOT NULL,
    destination             VARCHAR(150)  NOT NULL,
    code_hash               VARCHAR(64)   NOT NULL,
    attempts                INT           NOT NULL DEFAULT 0,
    expires_at              TIMESTAMP     NOT NULL,
    consumed_at             TIMESTAMP,
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_otps_guests FOREIGN KEY (guest_id) REFERENCES like_guests(id) ON DELETE CASCADE
);
CREATE INDEX idx_otps_guest_id ON like_otps(guest_id);
CREATE TRIGGER trg_otps_date_updated BEFORE UPDATE ON like_otps
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

-- ============================================================
--  like_uploads : resumable chunked upload sessions
-- ============================================================
CREATE TABLE like_uploads (
    id                      BIGSERIAL     PRIMARY KEY,
    upload_uid              VARCHAR(40)   NOT NULL UNIQUE,
    event_id                BIGINT        NOT NULL,
    guest_id                BIGINT        NOT NULL,
    original_filename       VARCHAR(255)  NOT NULL,
    declared_mime_type      VARCHAR(100),
    total_bytes             BIGINT        NOT NULL,
    chunk_size              INT           NOT NULL,
    total_chunks            INT           NOT NULL,
    caption                 VARCHAR(500),
    status                  VARCHAR(20)   NOT NULL DEFAULT 'INITIATED',
    error_message           TEXT,
    expires_at              TIMESTAMP     NOT NULL,
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_uploads_events FOREIGN KEY (event_id) REFERENCES like_events(id) ON DELETE CASCADE,
    CONSTRAINT fk_uploads_guests FOREIGN KEY (guest_id) REFERENCES like_guests(id) ON DELETE CASCADE
);
CREATE INDEX idx_uploads_event_id ON like_uploads(event_id);
CREATE INDEX idx_uploads_status   ON like_uploads(status);
CREATE TRIGGER trg_uploads_date_updated BEFORE UPDATE ON like_uploads
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

-- ============================================================
--  like_media
-- ============================================================
CREATE TABLE like_media (
    id                      BIGSERIAL     PRIMARY KEY,
    media_uid               VARCHAR(40)   NOT NULL UNIQUE,
    event_id                BIGINT        NOT NULL,
    guest_id                BIGINT,
    media_type              VARCHAR(10)   NOT NULL,
    mime_type               VARCHAR(100)  NOT NULL,
    file_extension          VARCHAR(10)   NOT NULL,
    original_filename       VARCHAR(255),
    size_bytes              BIGINT        NOT NULL,
    checksum_sha256         VARCHAR(64)   NOT NULL,
    width                   INT,
    height                  INT,
    duration_seconds        NUMERIC(10, 2),
    caption                 VARCHAR(500),
    local_path              VARCHAR(500),             -- relative to storage root; NULL once removed after sync
    thumbnail_path          VARCHAR(500),
    storage_provider        VARCHAR(30)   NOT NULL DEFAULT 'LOCAL',
    storage_connection_id   BIGINT,
    remote_ref              VARCHAR(500),
    sync_status             VARCHAR(20)   NOT NULL DEFAULT 'LOCAL',
    sync_attempts           INT           NOT NULL DEFAULT 0,
    sync_next_attempt_at    TIMESTAMP,
    sync_error              TEXT,
    moderation_status       VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    moderated_by            BIGINT,
    moderated_at            TIMESTAMP,
    status                  VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_media_events FOREIGN KEY (event_id) REFERENCES like_events(id) ON DELETE CASCADE,
    CONSTRAINT fk_media_guests FOREIGN KEY (guest_id) REFERENCES like_guests(id) ON DELETE SET NULL,
    CONSTRAINT fk_media_storage_connections FOREIGN KEY (storage_connection_id)
        REFERENCES like_storage_connections(id) ON DELETE SET NULL
);
CREATE INDEX idx_media_event_id          ON like_media(event_id);
CREATE INDEX idx_media_guest_id          ON like_media(guest_id);
CREATE INDEX idx_media_moderation_status ON like_media(event_id, moderation_status);
CREATE INDEX idx_media_sync_status       ON like_media(sync_status);
CREATE INDEX idx_media_checksum_sha256   ON like_media(event_id, checksum_sha256);
CREATE TRIGGER trg_media_date_updated BEFORE UPDATE ON like_media
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

-- ============================================================
--  like_webhook_deliveries
-- ============================================================
CREATE TABLE like_webhook_deliveries (
    id                      BIGSERIAL     PRIMARY KEY,
    delivery_uid            VARCHAR(40)   NOT NULL UNIQUE,
    tenant_id               BIGINT        NOT NULL,
    event_type              VARCHAR(50)   NOT NULL,
    payload                 JSONB         NOT NULL,
    status                  VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    attempts                INT           NOT NULL DEFAULT 0,
    next_attempt_at         TIMESTAMP     NOT NULL DEFAULT NOW(),
    response_code           INT,
    last_error              TEXT,
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_webhook_deliveries_tenants FOREIGN KEY (tenant_id) REFERENCES like_tenants(id) ON DELETE CASCADE
);
CREATE INDEX idx_webhook_deliveries_status ON like_webhook_deliveries(status, next_attempt_at);
CREATE TRIGGER trg_webhook_deliveries_date_updated BEFORE UPDATE ON like_webhook_deliveries
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

-- ============================================================
--  like_audit_logs
-- ============================================================
CREATE TABLE like_audit_logs (
    id                      BIGSERIAL     PRIMARY KEY,
    actor_type              VARCHAR(20)   NOT NULL,
    actor_id                BIGINT,
    action                  VARCHAR(60)   NOT NULL,
    entity                  VARCHAR(60),
    entity_id               VARCHAR(60),
    details                 JSONB,
    ip_address              VARCHAR(64),
    date_created            TIMESTAMP     NOT NULL DEFAULT NOW(),
    date_updated            TIMESTAMP     NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_audit_logs_entity ON like_audit_logs(entity, entity_id);
