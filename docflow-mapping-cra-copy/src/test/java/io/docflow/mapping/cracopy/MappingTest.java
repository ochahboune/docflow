package io.docflow.mapping.cracopy;

import io.docflow.api.Inputs;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.read.DocxReader;
import io.docflow.api.render.Renderer;
import org.junit.jupiter.api.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Acceptance: with B's own inputs (A docx + numero taken from B), the rendered
 * DOCX reproduces every original B value. One assertion per tag — 10/10.
 */
class MappingTest {

    static byte[] bBytes;
    static byte[] templateBytes;

    @BeforeAll
    static void loadFixtures() throws Exception {
        bBytes = Files.readAllBytes(Path.of("out/B_exemple.docx"));
        try (InputStream in = MappingTest.class.getResourceAsStream("/templates/cra-copy.docx")) {
            assertThat(in).as("committed template must be on main classpath").isNotNull();
            templateBytes = in.readAllBytes();
        }
    }

    @Test
    void rendering_withBsOwnInputs_reproducesEveryOriginalValue() throws Exception {
        CraCopyMapping m = new CraCopyMapping();
        SourceDocument a = DocxReader.read(
            Files.readAllBytes(Path.of("in/A_exemple.docx")),
            Locale.forLanguageTag("fr-MA"));
        CraCopyTarget t = m.map(m.read(a),
            Inputs.of(Map.of("numero_facture", "FAC-2026-0001")));
        byte[] rendered = Renderer.renderDocx(templateBytes, t);
        String bText   = flatten(bBytes);
        String renText = flatten(rendered);

        String[] expected = {
            "FAC-2026-0001",
            "Atlas Conseil SARL",
            "Novembre 2026",
            "19",
            "3 000,00",
            "20",
            "57 000,00",
            "11 400,00",
            "68 400,00",
            "soixante-huit mille quatre cents dirhams"
        };
        int matched = 0;
        for (String v : expected) {
            assertThat(bText).as("B sanity: contains " + v).contains(v);
            assertThat(renText).as("rendered contains " + v).contains(v);
            matched++;
        }
        assertThat(matched).as("10/10 B values reproduced").isEqualTo(expected.length);
    }

    @Test
    void every_template_tag_is_a_field_on_generated_target() throws Exception {
        String text = flatten(templateBytes);
        java.util.Set<String> placeholders = new java.util.TreeSet<>();
        Matcher m = Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z_0-9]*)\\}\\}").matcher(text);
        while (m.find()) placeholders.add(m.group(1));
        java.util.Set<String> fields = new java.util.TreeSet<>();
        for (var rc : CraCopyTarget.class.getRecordComponents()) fields.add(rc.getName());
        assertThat(placeholders).isSubsetOf(fields);
    }

    private static String flatten(byte[] docx) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (var doc = new org.apache.poi.xwpf.usermodel.XWPFDocument(new ByteArrayInputStream(docx))) {
            for (var el : doc.getBodyElements()) {
                if (el instanceof org.apache.poi.xwpf.usermodel.XWPFParagraph p) sb.append(p.getText()).append('\n');
                else if (el instanceof org.apache.poi.xwpf.usermodel.XWPFTable t) {
                    for (var row : t.getRows()) for (var c : row.getTableCells()) sb.append(c.getText()).append('\n');
                }
            }
        }
        return sb.toString();
    }
}
