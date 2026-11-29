-- Shared projects: members with roles, invitation links, authorship, private knowledge items,
-- per-file visibility of PDFs and optimistic locking (version) for concurrent editing.

-- ---------- Members ----------
CREATE TABLE project_member (
    project_id BIGINT      NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    user_id    BIGINT      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    role       VARCHAR(10) NOT NULL,
    joined_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (project_id, user_id),
    CONSTRAINT ck_project_member_role CHECK (role IN ('OWNER', 'EDITOR', 'READER'))
);

CREATE INDEX ix_project_member_user ON project_member (user_id);

-- Existing projects: the creator becomes owner.
INSERT INTO project_member (project_id, user_id, role, joined_at)
SELECT id, owner_id, 'OWNER', created_at FROM project;

-- owner_id now only records who created the project; access is decided by project_member.
ALTER TABLE project RENAME COLUMN owner_id TO created_by;
ALTER INDEX ix_project_owner RENAME TO ix_project_created_by;
-- Deleting the creator's account must not delete a project that others still work on.
ALTER TABLE project DROP CONSTRAINT project_owner_id_fkey;
ALTER TABLE project ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE project ADD CONSTRAINT fk_project_created_by
    FOREIGN KEY (created_by) REFERENCES app_user (id) ON DELETE SET NULL;

-- ---------- Invitation links ----------
-- Only the SHA-256 hash of the token is stored; the link is shown once when it is created.
CREATE TABLE project_invitation (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id BIGINT      NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    token_hash CHAR(64)    NOT NULL,
    role       VARCHAR(10) NOT NULL,
    created_by BIGINT REFERENCES app_user (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    uses       INT         NOT NULL DEFAULT 0,
    CONSTRAINT uq_project_invitation_token UNIQUE (token_hash),
    CONSTRAINT ck_project_invitation_role CHECK (role IN ('EDITOR', 'READER'))
);

CREATE INDEX ix_project_invitation_project ON project_invitation (project_id);

-- ---------- Authorship and optimistic locking ----------
ALTER TABLE reference_entry
    ADD COLUMN created_by BIGINT REFERENCES app_user (id) ON DELETE SET NULL,
    ADD COLUMN updated_by BIGINT REFERENCES app_user (id) ON DELETE SET NULL,
    ADD COLUMN version    BIGINT NOT NULL DEFAULT 0;

ALTER TABLE knowledge_item
    ADD COLUMN created_by   BIGINT REFERENCES app_user (id) ON DELETE SET NULL,
    ADD COLUMN updated_by   BIGINT REFERENCES app_user (id) ON DELETE SET NULL,
    ADD COLUMN private_item BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN version      BIGINT  NOT NULL DEFAULT 0;

-- PDFs: the uploader decides who sees a file. Existing files stay private to the project creator,
-- so that inviting someone later does not share them unasked.
ALTER TABLE reference_attachment
    ADD COLUMN uploaded_by BIGINT REFERENCES app_user (id) ON DELETE SET NULL,
    ADD COLUMN shared      BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE reference_entry r SET created_by = p.created_by, updated_by = p.created_by
FROM project p WHERE p.id = r.project_id;

UPDATE knowledge_item k SET created_by = p.created_by, updated_by = p.created_by
FROM project p WHERE p.id = k.project_id;

UPDATE reference_attachment a SET uploaded_by = p.created_by
FROM project p WHERE p.id = a.project_id;

CREATE INDEX ix_knowledge_created_by ON knowledge_item (created_by);
