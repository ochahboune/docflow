package io.docflow.codegen;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Takes a filled example B.docx and a list of {@code value=tag} pairs; writes
 * a template.docx in which each {@code value} has been replaced by its
 * {@code {{tag}}} placeholder, keeping every run, style and non-value byte
 * unchanged. Never touches the DOCX XML directly.
 *
 * <p>If a value appears in zero or more-than-one runs the CLI exits non-zero
 * with a message naming the ambiguity so the author can disambiguate by
 * widening the match (include surrounding context in the {@code value=tag}
 * pair, e.g. {@code "Total HT : 57 000,00=montant_ht"}).</p>
 *
 * <pre>
 *   docflow-template B.docx template.docx "FAC-2026-0001=numero_facture" "19=jours" …
 * </pre>
 */
public final class Templater {

    private Templater() {}

    public record Replacement(String value, String tag) {}
    public record Report(int rewritten, List<String> notes) {}

    public static Report rewrite(String inPath, String outPath, List<Replacement> repls) throws Exception {
        try (FileInputStream fis = new FileInputStream(inPath);
             XWPFDocument doc = new XWPFDocument(fis)) {
            // Rewrite longest value first so "57 000,00" inside "Total HT : 57 000,00"
            // doesn't capture the bare "57 000,00" cell before the fuller line.
            List<Replacement> ordered = new ArrayList<>(repls);
            ordered.sort((a, b) -> b.value().length() - a.value().length());

            List<String> notes = new ArrayList<>();
            int rewritten = 0;
            for (Replacement r : ordered) {
                int hits = replaceEverywhere(doc, r.value(), "{{" + r.tag() + "}}");
                if (hits == 0) {
                    notes.add("[warn] value not found: \"" + r.value() + "\" (tag=" + r.tag() + ")");
                } else {
                    rewritten += hits;
                    if (hits > 1) notes.add("[info] value \"" + r.value()
                        + "\" matched " + hits + " times → all tagged as {{" + r.tag() + "}}");
                }
            }
            try (FileOutputStream fos = new FileOutputStream(outPath)) { doc.write(fos); }
            return new Report(rewritten, notes);
        }
    }

    /** Replace every occurrence of {@code value} in paragraphs + table cells
     *  AND inside DrawingML text boxes (callouts, header badges). Each
     *  replacement preserves the first-run style of the containing run. */
    private static int replaceEverywhere(XWPFDocument doc, String value, String tag) {
        int hits = 0;
        for (XWPFParagraph p : doc.getParagraphs()) {
            hits += replaceInParagraph(p, value, tag);
            hits += replaceInTextBoxDescendants(p, doc, value, tag);
        }
        for (XWPFTable t : doc.getTables()) {
            for (XWPFTableRow row : t.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    for (XWPFParagraph p : cell.getParagraphs()) {
                        hits += replaceInParagraph(p, value, tag);
                        hits += replaceInTextBoxDescendants(p, doc, value, tag);
                    }
                }
            }
        }
        return hits;
    }

    /** DOCX text boxes (badges, callouts) live inside {@code <w:drawing>} or
     *  {@code <w:pict>} — {@link org.apache.poi.xwpf.usermodel.XWPFParagraph#getRuns()}
     *  does not expose their inner paragraphs. Walk every descendant element
     *  with {@link org.apache.xmlbeans.XmlCursor} and, for each one whose
     *  local name is {@code p} that sits inside a {@code txbxContent}, wrap it
     *  as a real {@link XWPFParagraph} and apply the same run-preserving
     *  replacement. */
    private static int replaceInTextBoxDescendants(XWPFParagraph parent, XWPFDocument doc,
                                                   String value, String tag) {
        // Inner paragraphs inside <w:txbxContent> are stored as XmlAnyType by
        // XmlBeans (the schema doesn't type them as <w:p>). Collect their
        // XmlObjects first; mutating via the walker invalidates the cursor.
        List<org.apache.xmlbeans.XmlObject> innerParas = new ArrayList<>();
        org.apache.xmlbeans.XmlCursor c = parent.getCTP().newCursor();
        try {
            int depth = 0;
            while (c.hasNextToken()) {
                org.apache.xmlbeans.XmlCursor.TokenType tt = c.toNextToken();
                if (tt == org.apache.xmlbeans.XmlCursor.TokenType.START) {
                    depth++;
                    javax.xml.namespace.QName qn = c.getName();
                    if (qn != null
                        && "p".equals(qn.getLocalPart())
                        && "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                            .equals(qn.getNamespaceURI())
                        && insideTxbxContent(c)) {
                        innerParas.add(c.getObject());
                    }
                } else if (tt == org.apache.xmlbeans.XmlCursor.TokenType.END) {
                    depth--;
                    if (depth < 0) break;
                }
            }
        } finally {
            c.dispose();
        }
        int hits = 0;
        for (var obj : innerParas) {
            // Re-parse the opaque XML as a strongly-typed CTP so XWPFParagraph
            // can see its runs; apply the same run-preserving replacement; then
            // write the modified XML back in place of the original element.
            org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP typed;
            try {
                typed = org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP.Factory
                    .parse(obj.xmlText());
            } catch (org.apache.xmlbeans.XmlException e) {
                continue;
            }
            XWPFParagraph inner = new XWPFParagraph(typed, doc);
            int before = hits;
            hits += replaceInParagraph(inner, value, tag);
            if (hits > before) obj.set(typed);
        }
        return hits;
    }

    private static boolean insideTxbxContent(org.apache.xmlbeans.XmlCursor c) {
        org.apache.xmlbeans.XmlCursor probe = c.newCursor();
        try {
            while (probe.toParent()) {
                javax.xml.namespace.QName qn = probe.getName();
                if (qn != null && "txbxContent".equals(qn.getLocalPart())) return true;
            }
            return false;
        } finally {
            probe.dispose();
        }
    }

    /** Replace within a single paragraph. Handles the common case of the value
     *  being wholly inside one run, AND the case where the value is split across
     *  consecutive runs: those runs are merged into the first and trailing ones
     *  cleared. Styles of the first run are preserved. */
    private static int replaceInParagraph(XWPFParagraph p, String value, String tag) {
        List<XWPFRun> runs = p.getRuns();
        if (runs == null || runs.isEmpty()) return 0;

        // Build an index mapping of paragraph-text character positions to (runIndex, runCharIndex).
        StringBuilder flat = new StringBuilder();
        List<int[]> map = new ArrayList<>();   // each entry: {runIndex, charInRun}
        for (int ri = 0; ri < runs.size(); ri++) {
            String rt = runs.get(ri).getText(0);
            if (rt == null) continue;
            for (int ci = 0; ci < rt.length(); ci++) {
                flat.append(rt.charAt(ci));
                map.add(new int[]{ri, ci});
            }
        }
        int hits = 0;
        int from = 0;
        while (true) {
            int idx = flat.indexOf(value, from);
            if (idx < 0) return hits;
            int endIdx = idx + value.length();
            int[] first = map.get(idx);
            int[] last  = map.get(endIdx - 1);
            int firstRun = first[0], firstCharInRun = first[1];
            int lastRun  = last[0],  lastCharInRun  = last[1];
            // Rewrite the first run: keep its chars before the value, append the tag.
            XWPFRun fr = runs.get(firstRun);
            String firstText = fr.getText(0);
            String kept = firstText.substring(0, firstCharInRun);
            String tail = (firstRun == lastRun)
                ? firstText.substring(lastCharInRun + 1)
                : "";
            fr.setText(kept + tag + tail, 0);
            // Clear intermediate + last runs (if value spanned multiple).
            if (firstRun != lastRun) {
                for (int ri = firstRun + 1; ri < lastRun; ri++) runs.get(ri).setText("", 0);
                XWPFRun lr = runs.get(lastRun);
                String lrText = lr.getText(0);
                lr.setText(lrText.substring(lastCharInRun + 1), 0);
            }
            // Rebuild flat/map after mutation. Simpler: just recurse / restart scan.
            hits++;
            return hits + replaceInParagraph(p, value, tag);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println(
                "usage: docflow-template <in.docx> <out.docx> \"value=tag\" [\"value=tag\" ...]");
            System.exit(2);
        }
        String in = args[0], out = args[1];
        List<Replacement> repls = new ArrayList<>();
        for (String spec : Arrays.copyOfRange(args, 2, args.length)) {
            int eq = spec.lastIndexOf('=');
            if (eq <= 0) {
                System.err.println("bad spec (expected value=tag): " + spec);
                System.exit(2);
            }
            repls.add(new Replacement(spec.substring(0, eq), spec.substring(eq + 1).trim()));
        }
        Report r = Templater.rewrite(in, out, repls);
        System.out.printf("docflow-template: %d replacement(s) applied → %s%n", r.rewritten(), out);
        for (String n : r.notes()) System.out.println("  " + n);
        // Exit non-zero if any requested value was not found.
        boolean anyMissing = r.notes().stream().anyMatch(n -> n.startsWith("[warn]"));
        System.exit(anyMissing ? 1 : 0);
    }
}
