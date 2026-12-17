-- P2: which version of the terms (AGB) a user accepted at registration, and when.
ALTER TABLE app_user ADD COLUMN terms_version VARCHAR(40);
ALTER TABLE app_user ADD COLUMN terms_accepted_at TIMESTAMPTZ;

-- P7 (privacy policy): users can object to the usage statistics on their account page.
ALTER TABLE app_user ADD COLUMN metrics_opt_out BOOLEAN NOT NULL DEFAULT FALSE;
