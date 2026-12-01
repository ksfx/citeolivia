package com.citeolivia.library.map;

import com.citeolivia.library.ReferenceDraft;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Access to OpenAlex. Only DOIs and OpenAlex ids are sent, never user data. */
public interface OpenAlexClient {

    /** Works with these DOIs, including their references. Unknown DOIs are simply missing. */
    List<OpenAlexWork> worksByDoi(Collection<String> dois);

    /**
     * One work by DOI, with references. Unlike the batch filter this also resolves DOIs of works that
     * OpenAlex merged with another version (the returned work may then carry a different DOI).
     */
    Optional<OpenAlexWork> workByDoi(String doi);

    /** Works with these OpenAlex ids (without references). */
    List<OpenAlexWork> worksById(Collection<String> ids);

    /** Bibliographic data for one DOI (fallback for the import). */
    Optional<ReferenceDraft> draftByDoi(String doi);
}
