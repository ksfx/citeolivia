package com.citeolivia.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;

/** Unit tests of the manifest generator (no Spring context). */
class WordManifestTests {

    private static String providerOf(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
                .getElementsByTagNameNS("*", "ProviderName")
                .item(0)
                .getTextContent();
    }

    @Test
    void providerNameIsXmlEscapedAndKeepsUmlauts() throws Exception {
        String xml = WordManifest.xml("https://www.citeolivia.com/", "Müller & Söhne GmbH <Test>");
        assertThat(xml).contains("<ProviderName>Müller &amp; Söhne GmbH &lt;Test&gt;</ProviderName>");
        assertThat(xml).doesNotContain("&uuml;").contains("https://www.citeolivia.com/support\"");
        assertThat(providerOf(xml)).isEqualTo("Müller & Söhne GmbH <Test>");
    }

    @Test
    void blankProviderFallsBackAndLongNamesAreCut() throws Exception {
        assertThat(providerOf(WordManifest.xml("https://x.example", null))).isEqualTo("CiteOlivia");
        assertThat(providerOf(WordManifest.xml("https://x.example", "  "))).isEqualTo("CiteOlivia");
        assertThat(providerOf(WordManifest.xml("https://x.example", "A".repeat(300))))
                .hasSize(250);
    }
}
