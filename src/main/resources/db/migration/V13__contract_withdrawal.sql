-- Electronic withdrawal function (AGB annex "Widerrufsbelehrung", built with P8).
-- The record stays as proof of receipt even after the account is deleted (user_id becomes NULL);
-- name and e-mail are part of the declaration itself.
CREATE TABLE contract_withdrawal (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id      BIGINT REFERENCES app_user (id) ON DELETE SET NULL,
    email        VARCHAR(320) NOT NULL,
    display_name VARCHAR(100) NOT NULL,
    statement    TEXT         NOT NULL,
    received_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    confirmed_at TIMESTAMPTZ
);

CREATE INDEX ix_contract_withdrawal_user ON contract_withdrawal (user_id);
