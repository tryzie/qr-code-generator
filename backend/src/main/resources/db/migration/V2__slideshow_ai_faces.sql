-- ============================================================
--  EventDrop schema v2: live slideshow, AI tagging, face search
-- ============================================================

-- Slideshow link for venue screens (separate from the upload QR so it can be rotated on its own)
ALTER TABLE like_events ADD COLUMN slideshow_token VARCHAR(64);
UPDATE like_events SET slideshow_token = REPLACE(gen_random_uuid()::text, '-', '') || REPLACE(gen_random_uuid()::text, '-', '');
ALTER TABLE like_events ALTER COLUMN slideshow_token SET NOT NULL;
CREATE UNIQUE INDEX idx_events_slideshow_token ON like_events(slideshow_token);

ALTER TABLE like_event_settings
    ADD COLUMN slideshow_interval_seconds INT     NOT NULL DEFAULT 8,
    ADD COLUMN slideshow_show_qr          BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN slideshow_include_videos   BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN slideshow_show_captions    BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN ai_tagging_enabled         BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN ai_hold_flagged            BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN face_search_enabled        BOOLEAN NOT NULL DEFAULT FALSE;

-- Web/slideshow-sized copy, AI labels and face-index state per upload
ALTER TABLE like_media
    ADD COLUMN display_path        VARCHAR(500),
    ADD COLUMN ai_status           VARCHAR(20)  NOT NULL DEFAULT 'NONE',   -- NONE | PENDING | DONE | SKIPPED | FAILED
    ADD COLUMN ai_attempts         INT          NOT NULL DEFAULT 0,
    ADD COLUMN ai_next_attempt_at  TIMESTAMP,
    ADD COLUMN ai_error            TEXT,
    ADD COLUMN ai_description      VARCHAR(500),
    ADD COLUMN ai_people_count     INT,
    ADD COLUMN ai_flagged          BOOLEAN      NOT NULL DEFAULT FALSE,
    ADD COLUMN ai_flag_reason      VARCHAR(300),
    ADD COLUMN face_status         VARCHAR(20)  NOT NULL DEFAULT 'NONE',   -- NONE | PENDING | DONE | FAILED
    ADD COLUMN face_count          INT;
CREATE INDEX idx_media_ai_status   ON like_media(ai_status);
CREATE INDEX idx_media_face_status ON like_media(face_status);

-- ============================================================
--  like_media_tags
-- ============================================================
CREATE TABLE like_media_tags (
    id              BIGSERIAL    PRIMARY KEY,
    media_id        BIGINT       NOT NULL,
    event_id        BIGINT       NOT NULL,
    tag             VARCHAR(60)  NOT NULL,
    source          VARCHAR(10)  NOT NULL DEFAULT 'AI',
    date_created    TIMESTAMP    NOT NULL DEFAULT NOW(),
    date_updated    TIMESTAMP    NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_media_tags_media  FOREIGN KEY (media_id) REFERENCES like_media(id)  ON DELETE CASCADE,
    CONSTRAINT fk_media_tags_events FOREIGN KEY (event_id) REFERENCES like_events(id) ON DELETE CASCADE,
    CONSTRAINT uq_media_tags_media_tag UNIQUE (media_id, tag)
);
CREATE INDEX idx_media_tags_event_tag ON like_media_tags(event_id, tag);
CREATE TRIGGER trg_media_tags_date_updated BEFORE UPDATE ON like_media_tags
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();

-- ============================================================
--  like_media_faces : one row per detected face (biometric data - deleted with the media,
--  or for the whole event when face search is switched off)
-- ============================================================
CREATE TABLE like_media_faces (
    id              BIGSERIAL    PRIMARY KEY,
    media_id        BIGINT       NOT NULL,
    event_id        BIGINT       NOT NULL,
    embedding       BYTEA        NOT NULL,             -- 128 float32, L2-normalised
    box_x           INT          NOT NULL,
    box_y           INT          NOT NULL,
    box_w           INT          NOT NULL,
    box_h           INT          NOT NULL,
    score           NUMERIC(5,4) NOT NULL,
    date_created    TIMESTAMP    NOT NULL DEFAULT NOW(),
    date_updated    TIMESTAMP    NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_media_faces_media  FOREIGN KEY (media_id) REFERENCES like_media(id)  ON DELETE CASCADE,
    CONSTRAINT fk_media_faces_events FOREIGN KEY (event_id) REFERENCES like_events(id) ON DELETE CASCADE
);
CREATE INDEX idx_media_faces_event_id ON like_media_faces(event_id);
CREATE INDEX idx_media_faces_media_id ON like_media_faces(media_id);
CREATE TRIGGER trg_media_faces_date_updated BEFORE UPDATE ON like_media_faces
    FOR EACH ROW EXECUTE FUNCTION fn_set_date_updated();
