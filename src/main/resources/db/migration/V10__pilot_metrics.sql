-- Pilot metrics (P7): course code at the account and server-side usage events.
-- No cookies, no third parties. One row per user, event type and day; deleted with the account.

ALTER TABLE app_user ADD COLUMN course_code VARCHAR(40);
CREATE INDEX ix_app_user_course ON app_user (course_code);

CREATE TABLE usage_event (
    user_id  BIGINT      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    type     VARCHAR(20) NOT NULL,
    day      DATE        NOT NULL,
    first_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, type, day),
    CONSTRAINT ck_usage_event_type CHECK (type IN ('REGISTERED', 'REFERENCE_CREATED', 'WORD_CITATION', 'ACTIVE'))
);

CREATE INDEX ix_usage_event_type_day ON usage_event (type, day);

-- Existing accounts: registration and first references from the data that already exists.
INSERT INTO usage_event (user_id, type, day, first_at)
SELECT id, 'REGISTERED', created_at::date, created_at FROM app_user;

INSERT INTO usage_event (user_id, type, day, first_at)
SELECT created_by, 'REFERENCE_CREATED', created_at::date, min(created_at)
FROM reference_entry WHERE created_by IS NOT NULL
GROUP BY created_by, created_at::date;
