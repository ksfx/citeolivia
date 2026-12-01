-- The first version of the OpenAlex cache recorded DOIs of merged works (preprint + published version)
-- as unknown. Forget these misses so they are looked up again (cache only, no user data).
DELETE FROM openalex_doi WHERE openalex_id IS NULL;
