package io.docflow.api.test;

import io.docflow.api.render.Renderer;
import org.apache.poi.xwpf.usermodel.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Test kit: align a TargetDto against a filled B example and assert every
 * field matches after fr-MA normalisation.
 *
 * <p>Usage from a MappingTest:</p>
 * <pre>
 *   Facture t = mapping.map(mapping.read(DocxReader.read(A)), Inputs.empty());
 *   DocflowAssertions.assertMatches(t, Path.of("src/main/resources/out/B_exemple.docx"),
 *                                   Path.of("src/main/resources/out/template.docx"));
 * </pre>
 *
 * <p>Alignment uses the same {@code {{tag}} vs filled text} regex trick as
 * the production path, so the same human-readable template drives both.</p>
 */
public final class DocflowAssertions {

    private DocflowAssertions() {}

    public static void assertMatches(Object target, Path bExample, Path template) throws IOException {
        byte[] tplBytes = Files.readAllBytes(template);
        byte[] bBytes   = Files.readAllBytes(bExample);

        Map<String, String> extracted = extractFromB(tplBytes, bBytes);
        Map<String, Object> actual    = Renderer.fieldsAsMap(target);

        List<String> mismatches = new ArrayList<>();
        for (Map.Entry<String, String> e : extracted.entrySet()) {
            String key = e.getKey();
            String expected = e.getValue();
            Object got = actual.get(key);
            if (got == null) {
                mismatches.add(key + ": expected=" + expected + " but target has no value");
                continue;
            }
            String actualStr = got instanceof BigDecimal bd ? bd.toPlainString() : got.toString();
            if (!normalisedEquals(actualStr, expected)) {
                mismatches.add(key + ": expected=" + expected + " got=" + actualStr);
            }
        }
        if (!mismatches.isEmpty()) {
            throw new AssertionError("assertMatches failed on " + mismatches.size()
                + " field(s):\n  " + String.join("\n  ", mismatches));
        }
    }

    /** Aligns template (with {{tags}}) against filled B; for each tag, captures
     *  the text that sits in the same position in B. DOCX only. */
    static Map<String, String> extractFromB(byte[] templateDocx, byte[] filledDocx) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        try (XWPFDocument tpl    = new XWPFDocument(new ByteArrayInputStream(templateDocx));
             XWPFDocument filled = new XWPFDocument(new ByteArrayInputStream(filledDocx))) {
            List<IBodyElement> te = tpl.getBodyElements();
            List<IBodyElement> fe = filled.getBodyElements();
            int n = Math.min(te.size(), fe.size());
            for (int i = 0; i < n; i++) {
                if (te.get(i) instanceof XWPFParagraph tp && fe.get(i) instanceof XWPFParagraph fp) {
                    alignPair(tp.getText(), fp.getText(), out);
                } else if (te.get(i) instanceof XWPFTable tt && fe.get(i) instanceof XWPFTable ft) {
                    for (int r = 0; r < Math.min(tt.getRows().size(), ft.getRows().size()); r++) {
                        List<XWPFTableCell> tc = tt.getRows().get(r).getTableCells();
                        List<XWPFTableCell> fc = ft.getRows().get(r).getTableCells();
                        for (int c = 0; c < Math.min(tc.size(), fc.size()); c++) {
                            alignPair(tc.get(c).getText().trim(), fc.get(c).getText().trim(), out);
                        }
                    }
                }
            }
        }
        return out;
    }

    private static final Pattern PH = Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");

    private static void alignPair(String tmplText, String filledText, Map<String, String> out) {
        String tmpl   = tmplText.replace(' ', ' ').replace(' ', ' ');
        String filled = filledText.replace(' ', ' ').replace(' ', ' ');
        Matcher m = PH.matcher(tmpl);
        List<String> names = new ArrayList<>();
        while (m.find()) names.add(m.group(1));
        if (names.isEmpty()) return;
        StringBuilder regex = new StringBuilder("^");
        int pos = 0;
        for (String n : names) {
            String ph = "{{" + n + "}}";
            int idx = tmpl.indexOf(ph, pos);
            regex.append(Pattern.quote(tmpl.substring(pos, idx))).append("(.+?)");
            pos = idx + ph.length();
        }
        if (pos < tmpl.length()) regex.append(Pattern.quote(tmpl.substring(pos)));
        regex.append("$");
        Matcher rm = Pattern.compile(regex.toString()).matcher(filled);
        if (rm.matches()) {
            for (int i = 0; i < names.size(); i++) out.put(names.get(i), rm.group(i + 1).trim());
        }
    }

    private static boolean normalisedEquals(String actual, String expected) {
        if (actual == null || expected == null) return actual == expected;
        String a = normalise(actual), e = normalise(expected);
        // Try numeric comparison first
        try { return new BigDecimal(a).compareTo(new BigDecimal(e)) == 0; }
        catch (NumberFormatException ignored) {}
        return actual.equalsIgnoreCase(expected);
    }

    private static String normalise(String s) {
        return s.replaceAll("[\\u202F\\u00A0\\s%]", "").replace(",", ".");
    }
}
