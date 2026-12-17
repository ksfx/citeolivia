-- Trial and paid plan (P9). Everything is inactive unless citeolivia.billing.enabled=true.
-- trial_ends_at stays NULL until the function is switched on; existing accounts then start their trial
-- on that day (never locked retroactively). billing_exempt: free access granted by an administrator.
ALTER TABLE app_user
    ADD COLUMN trial_ends_at        TIMESTAMPTZ,
    ADD COLUMN billing_exempt       BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN trial_reminder_14_at TIMESTAMPTZ,
    ADD COLUMN trial_reminder_3_at  TIMESTAMPTZ;

-- Paid plans, written by a payment provider adapter (none connected yet).
CREATE TABLE subscription (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    provider    VARCHAR(40)  NOT NULL,
    external_id VARCHAR(200) NOT NULL,
    status      VARCHAR(20)  NOT NULL,
    paid_until  TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_subscription_external UNIQUE (provider, external_id),
    CONSTRAINT ck_subscription_status CHECK (status IN ('PENDING', 'ACTIVE', 'CANCELLED'))
);

CREATE INDEX ix_subscription_user ON subscription (user_id);
