package com.citeolivia.library.map;

import com.citeolivia.library.ReferenceDraft;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Access to OpenAlex. Only DOIs and OpenAlex ids are sent, never user data. */
public interface OpenAlexClient {

    /** Works with these DOIs, including their references. Unknown DOIs are simply missing. */
    List<OpenAlexWork> worksByDoi(Collection<String> dois);

    /** Works with these OpenAlex ids (without references). */
    List<OpenAlexWork> worksById(Collection<String> ids);

    /** Bibliographic data for one DOI (fallback for the import). */
    Optional<ReferenceDraft> draftByDoi(String doi);
}
