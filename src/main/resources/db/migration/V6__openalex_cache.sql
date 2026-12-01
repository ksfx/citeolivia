-- Cache for the literature map (OpenAlex, CC0). Public bibliographic data only, shared by all projects.

CREATE TABLE openalex_work (
    openalex_id      VARCHAR(20) PRIMARY KEY,   -- e.g. W2919115771
    doi              VARCHAR(200),              -- lower case, without https://doi.org/
    title            TEXT,
    publication_year INT,
    cited_by_count   INT         NOT NULL DEFAULT 0,
    referenced_works TEXT,                      -- space separated OpenAlex ids; NULL = not loaded
    fetched_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_openalex_work_doi ON openalex_work (doi);

-- DOI -> OpenAlex id, including misses (openalex_id NULL) so unknown DOIs are not asked again and again.
CREATE TABLE openalex_doi (
    doi         VARCHAR(200) PRIMARY KEY,
    openalex_id VARCHAR(20),
    fetched_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
