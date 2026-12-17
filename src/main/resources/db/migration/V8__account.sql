-- Account self-service and admin support (P1): one-time password reset links, admin permission.

-- One-time links to set a new password. Only the SHA-256 hash of the token is stored.
-- purpose ADMIN = created by an administrator and handed over manually (24 h),
-- FORGOT = requested by the user via e-mail (P8, 1 h).
CREATE TABLE password_reset_token (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    token_hash CHAR(64)    NOT NULL,
    purpose    VARCHAR(10) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    used_at    TIMESTAMPTZ,
    CONSTRAINT uq_password_reset_token UNIQUE (token_hash),
    CONSTRAINT ck_password_reset_purpose CHECK (purpose IN ('ADMIN', 'FORGOT'))
);

CREATE INDEX ix_password_reset_user ON password_reset_token (user_id);

-- Admins may manage users (reset links, lock/unlock).
INSERT INTO permission (name) VALUES ('users:manage');
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r, permission p WHERE r.name = 'ADMIN' AND p.name = 'users:manage';
