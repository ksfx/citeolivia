-- Login protection (P3): failed login attempts per e-mail address and per IP address.
-- Keys are SHA-256 hashes ("email:<hash>", "ip:<hash>"); entries are removed after one day.
CREATE TABLE login_failure (
    throttle_key  VARCHAR(80) PRIMARY KEY,
    failures      INT         NOT NULL,
    last_failure  TIMESTAMPTZ NOT NULL,
    blocked_until TIMESTAMPTZ
);

CREATE INDEX ix_login_failure_last ON login_failure (last_failure);
