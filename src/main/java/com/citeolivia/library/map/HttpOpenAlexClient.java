package com.citeolivia.library.map;

import com.citeolivia.library.ReferenceDraft;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** OpenAlex REST API (https://api.openalex.org, data CC0). Batches of up to 50 values per request. */
@Component
class HttpOpenAlexClient implements OpenAlexClient {

    static final int BATCH = 50;
    private static final String BASE = "https://api.openalex.org/works?per-page=50&filter=";
    private static final String FIELDS_REFS = "&select=id,doi,title,publication_year,cited_by_count,referenced_works";
    private static final String FIELDS = "&select=id,doi,title,publication_year,cited_by_count";
    private static final String FIELDS_DRAFT =
            "&select=id,doi,title,publication_year,type,authorships,primary_location";

    private final RestClient http;

    HttpOpenAlexClient() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(20));
        this.http = RestClient.builder()
                .requestFactory(factory)
                .defaultHeader("User-Agent", "CiteOlivia/0.1 (literature management)")
                .build();
    }

    @Override
    public List<OpenAlexWork> worksByDoi(Collection<String> dois) {
        // '|' and ',' separate filter values and cannot occur in a queried DOI
        List<String> usable =
                dois.stream().filter(d -> !d.contains("|") && !d.contains(",")).toList();
        return batched(usable, "doi:", FIELDS_REFS);
    }

    @Override
    public Optional<OpenAlexWork> workByDoi(String doi) {
        try {
            String url = "https://api.openalex.org/works/doi:"
                    + org.springframework.web.util.UriUtils.encodePath(doi, StandardCharsets.UTF_8)
                    + "?" + FIELDS_REFS.substring(1);
            return OpenAlexJson.works(get(url)).stream().findFirst();
        } catch (org.springframework.web.client.HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    @Override
    public List<OpenAlexWork> worksById(Collection<String> ids) {
        return batched(List.copyOf(ids), "openalex_id:", FIELDS);
    }

    @Override
    public Optional<ReferenceDraft> draftByDoi(String doi) {
        if (doi.contains("|") || doi.contains(",")) {
            return Optional.empty();
        }
        return OpenAlexJson.draft(get(BASE + encode("doi:" + doi) + FIELDS_DRAFT));
    }

    private List<OpenAlexWork> batched(List<String> values, String prefix, String fields) {
        List<OpenAlexWork> result = new ArrayList<>();
        for (int i = 0; i < values.size(); i += BATCH) {
            String filter = prefix + String.join("|", values.subList(i, Math.min(i + BATCH, values.size())));
            result.addAll(OpenAlexJson.works(get(BASE + encode(filter) + fields)));
        }
        return result;
    }

    private String get(String url) {
        String body = http.get().uri(URI.create(url)).retrieve().body(String.class);
        return body == null ? "{}" : body;
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
