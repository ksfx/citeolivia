package com.citeolivia.web;

import com.citeolivia.user.Mailer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Operator and legal details for imprint, privacy policy and terms (P2). All values come from the
 * environment ({@code citeolivia.operator.*}, {@code citeolivia.hosting.*}, {@code
 * citeolivia.privacy.*}, {@code citeolivia.terms.*}) – nothing is in the code. While a required value
 * is missing the legal pages stay off (404), their links are hidden and no consent is recorded, so
 * that no placeholder is ever published.
 */
@Component
public class LegalInfo {

    /** Required properties with a short description for the startup warning. */
    static final Map<String, String> REQUIRED = new LinkedHashMap<>();

    static {
        REQUIRED.put("citeolivia.operator.name", "Name oder Firma mit Rechtsform");
        REQUIRED.put("citeolivia.operator.address", "Anschrift (Zeilen mit | trennen)");
        REQUIRED.put("citeolivia.operator.email", "Kontakt-E-Mail");
        REQUIRED.put("citeolivia.hosting.provider", "Hostinganbieter mit Land");
        REQUIRED.put("citeolivia.hosting.access-log", "welche Zugriffsdaten der Hoster speichert");
        REQUIRED.put("citeolivia.hosting.log-retention", "Löschfrist der Zugriffsdaten");
        REQUIRED.put("citeolivia.privacy.authority", "zuständige Datenschutzaufsicht mit Kontakt");
        REQUIRED.put("citeolivia.privacy.inquiry-retention", "Speicherdauer von Anfragen");
        REQUIRED.put("citeolivia.privacy.author-interest-confirmed", "Interessenabwägung Autorennamen (true/false)");
        REQUIRED.put("citeolivia.privacy.effective-date", "Stand der Datenschutzerklärung");
        REQUIRED.put("citeolivia.terms.version", "Version der AGB (wird bei der Registrierung gespeichert)");
        REQUIRED.put("citeolivia.terms.effective-date", "Stand der AGB");
        REQUIRED.put("citeolivia.terms.consumer-dispute", "Erklärung zur Verbraucherschlichtung");
    }

    /**
     * The withdrawal notice promises an online withdrawal function on the account page with a
     * confirmation on a durable medium (e-mail). It works only with e-mail configured, so the legal
     * pages need that too.
     */
    static final String WITHDRAWAL_FUNCTION =
            "E-Mail-Versand für die Eingangsbestätigung des Online-Widerrufs (spring.mail.host, citeolivia.mail.from)";

    private static final Logger log = LoggerFactory.getLogger(LegalInfo.class);

    private final Environment env;
    private final Mailer mailer;
    private final List<String> missing = new ArrayList<>();

    LegalInfo(Environment env, Mailer mailer) {
        this.env = env;
        this.mailer = mailer;
        for (String key : REQUIRED.keySet()) {
            String v = env.getProperty(key);
            if (v == null || v.isBlank() || v.contains("[")) {
                missing.add(key);
            }
        }
        if (!withdrawalFunctionAvailable()) {
            missing.add(WITHDRAWAL_FUNCTION);
        }
        if (!missing.isEmpty()) {
            log.warn(
                    "Rechtsseiten (Impressum, Datenschutz, AGB) bleiben aus – es fehlen: {}",
                    missing.stream()
                            .map(k -> REQUIRED.containsKey(k) ? k + " (" + REQUIRED.get(k) + ")" : k)
                            .toList());
        }
    }

    /** Overridable in tests (the pages themselves can be checked before the function exists). */
    boolean withdrawalFunctionAvailable() {
        return mailer.isEnabled()
                || Boolean.parseBoolean(env.getProperty("citeolivia.legal.test-ignore-withdrawal-function"));
    }

    /** Whether all required details are set – only then the legal pages are served. */
    public boolean isLive() {
        return missing.isEmpty();
    }

    public List<String> missing() {
        return List.copyOf(missing);
    }

    /** Value of {@code citeolivia.<key>}, or null if not set. */
    public String get(String key) {
        String v = env.getProperty("citeolivia." + key);
        return v == null || v.isBlank() ? null : v.strip();
    }

    /** Multi-line values (address): lines separated by "|". */
    public List<String> lines(String key) {
        String v = get(key);
        return v == null ? List.of() : List.of(v.split("\\s*\\|\\s*"));
    }

    public boolean flag(String key) {
        return Boolean.parseBoolean(get(key));
    }

    /** Contact for privacy questions: own address if set, otherwise the general contact. */
    public String privacyEmail() {
        String v = get("operator.privacy-email");
        return v != null ? v : get("operator.email");
    }

    public String termsVersion() {
        return get("terms.version");
    }
}
