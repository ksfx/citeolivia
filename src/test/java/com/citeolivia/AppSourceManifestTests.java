package com.citeolivia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * P10: the generated Word add-in manifest meets the formal requirements of a Microsoft AppSource
 * submission (Partner Center validation, certification policy 1120). Only checks what can be verified
 * without Word; the manual test matrix is on the wiki page "AppSource-Einreichung".
 */
class AppSourceManifestTests {

    static final String ADDIN_ID = "0efb4387-8ce7-4ccb-943f-e36690f8dd07";
    static final String BASE = "https://www.citeolivia.com";

    static String manifest(MockMvc mvc) throws Exception {
        return mvc.perform(get("/word/manifest.xml"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    static Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    /** First element with this local name (any namespace). */
    static Element element(Document doc, String localName) {
        NodeList list = doc.getElementsByTagNameNS("*", localName);
        assertThat(list.getLength()).as("<%s> present", localName).isPositive();
        return (Element) list.item(0);
    }

    static List<String> urls(String xml) {
        List<String> urls = new ArrayList<>();
        Matcher m = Pattern.compile("(https?://[^\"<\\s]+)").matcher(xml);
        while (m.find()) {
            if (!m.group(1).startsWith("http://schemas.microsoft.com/")
                    && !m.group(1).startsWith("http://www.w3.org/")) {
                urls.add(m.group(1));
            }
        }
        return urls;
    }

    @Nested
    @SpringBootTest
    @ActiveProfiles("test")
    @AutoConfigureMockMvc
    class WithoutOperator {

        @Autowired
        MockMvc mvc;

        @Test
        void identityAndVersion() throws Exception {
            Document doc = parse(manifest(mvc));
            assertThat(element(doc, "Id").getTextContent()).isEqualTo(ADDIN_ID);
            assertThat(element(doc, "Version").getTextContent()).matches("\\d+\\.\\d+\\.\\d+\\.\\d+");
            assertThat(element(doc, "ProviderName").getTextContent()).isEqualTo("CiteOlivia");
        }

        @Test
        void lengthsAndRequirements() throws Exception {
            Document doc = parse(manifest(mvc));
            assertThat(element(doc, "DisplayName").getAttribute("DefaultValue"))
                    .isNotBlank()
                    .hasSizeLessThanOrEqualTo(125);
            assertThat(element(doc, "Description").getAttribute("DefaultValue"))
                    .isNotBlank()
                    .hasSizeLessThanOrEqualTo(250);
            assertThat(element(doc, "DefaultLocale").getTextContent()).isEqualTo("de-DE");
            Element set = element(doc, "Set");
            assertThat(set.getAttribute("Name")).isEqualTo("WordApi");
            assertThat(set.getAttribute("MinVersion")).isEqualTo("1.3");
            assertThat(element(doc, "Permissions").getTextContent()).isEqualTo("ReadWriteDocument");
        }

        @Test
        void allUrlsAreHttpsOnTheAppDomain() throws Exception {
            String xml = manifest(mvc);
            List<String> urls = urls(xml);
            assertThat(urls).isNotEmpty().allMatch(u -> u.startsWith(BASE + "/") || u.equals(BASE));
            assertThat(element(parse(xml), "AppDomain").getTextContent()).isEqualTo(BASE);
        }

        @Test
        void iconsHaveExactSizes() throws Exception {
            Document doc = parse(manifest(mvc));
            assertIcon(element(doc, "IconUrl").getAttribute("DefaultValue"), 32);
            assertIcon(element(doc, "HighResolutionIconUrl").getAttribute("DefaultValue"), 64);
            NodeList images = doc.getElementsByTagNameNS("*", "Image");
            int checked = 0;
            for (int i = 0; i < images.getLength(); i++) {
                Element image = (Element) images.item(i);
                if (image.hasAttribute("id") && image.hasAttribute("DefaultValue")) {
                    int size = Integer.parseInt(image.getAttribute("id").replaceAll("\\D+", ""));
                    assertIcon(image.getAttribute("DefaultValue"), size);
                    checked++;
                }
            }
            assertThat(checked).as("ribbon icons 16/32/80").isEqualTo(3);
        }

        private void assertIcon(String url, int size) throws Exception {
            String path = URI.create(url).getPath();
            byte[] png = mvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray();
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            assertThat(image).as(path).isNotNull();
            assertThat(image.getWidth()).as(path + " width").isEqualTo(size);
            assertThat(image.getHeight()).as(path + " height").isEqualTo(size);
            try (InputStream in = getClass().getResourceAsStream("/static" + path)) {
                assertThat(in).as("packaged " + path).isNotNull();
            }
        }

        @Test
        void referencedPagesAreReachableWithoutLogin() throws Exception {
            Document doc = parse(manifest(mvc));
            String support = element(doc, "SupportUrl").getAttribute("DefaultValue");
            assertThat(support).isEqualTo(BASE + "/support");
            for (String url : List.of(
                    support,
                    element(doc, "SourceLocation").getAttribute("DefaultValue"),
                    BASE + "/word/login",
                    BASE + "/word-add-in")) {
                String path = URI.create(url).getPath();
                int code = mvc.perform(get(path)).andReturn().getResponse().getStatus();
                if (path.equals("/word/taskpane")) {
                    assertThat(code).as(path + " redirects to the add-in login").isEqualTo(302);
                } else {
                    assertThat(code).as(path).isEqualTo(200);
                }
            }
        }
    }
}
