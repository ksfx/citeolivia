-- Literature matrix (P6): own criteria per project (columns), one short text per reference and
-- criterion (cells). A cell can be kept in sync with a knowledge item.

CREATE TABLE matrix_criterion (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id BIGINT       NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    name       VARCHAR(100) NOT NULL,
    position   INT          NOT NULL DEFAULT 0
);

CREATE INDEX ix_matrix_criterion_project ON matrix_criterion (project_id);

CREATE TABLE matrix_cell (
    reference_entry_id BIGINT      NOT NULL REFERENCES reference_entry (id) ON DELETE CASCADE,
    criterion_id       BIGINT      NOT NULL REFERENCES matrix_criterion (id) ON DELETE CASCADE,
    project_id         BIGINT      NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    text               TEXT        NOT NULL,
    page_range         VARCHAR(50),
    knowledge_item_id  BIGINT REFERENCES knowledge_item (id) ON DELETE SET NULL,
    updated_by         BIGINT REFERENCES app_user (id) ON DELETE SET NULL,
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (reference_entry_id, criterion_id)
);

CREATE INDEX ix_matrix_cell_project ON matrix_cell (project_id);
