package io.docflow.mapping.cra;

import org.apache.poi.xwpf.usermodel.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * B_facture_attendue.docx is the canonical static fixture — committed under
 * {@code src/test/resources/fixtures/}. This class only helps author it
 * once (via {@link #main}) and to derive the matching
 * {@code templates/facture.docx} by in-place text-run replacement, so
 * template and B share the exact same runs and styles.
 *
 * <p>No programmatic re-generation of B during tests: whatever is checked in
 * is the source of truth.</p>
 */
public final class FixtureBuilder {

    private FixtureBuilder() {}

    // ── A_cra_novembre fixture ──────────────────────────────────────────────

    public static byte[] craA() throws IOException {
        return simpleDoc(
            "CRA — Novembre 2026",
            "Client : Atlas Conseil SARL",
            "Mois : Novembre 2026",
            "Nombre de jours : 19",
            "Taux journalier : 3000"
        );
    }

    /** CRA without the Nombre de jours line — used to exercise the per-field
     *  "missing value empties only its own field" behaviour. */
    public static byte[] craA_withoutJours() throws IOException {
        return simpleDoc(
            "CRA — Novembre 2026",
            "Client : Atlas Conseil SARL",
            "Mois : Novembre 2026",
            "Taux journalier : 3000"
        );
    }

    // ── authoring the committed B fixture ───────────────────────────────────

    /** Build the real B invoice layout. */
    static byte[] buildB() throws IOException {
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFParagraph title = doc.createParagraph();
            title.setAlignment(ParagraphAlignment.CENTER);
            XWPFRun titleRun = title.createRun();
            titleRun.setBold(true);
            titleRun.setFontSize(18);
            titleRun.setText("FACTURE");

            addKV(doc, "Facture n° : ", "FAC-2026-0001");
            blank(doc);
            addKV(doc, "Client : ",  "Atlas Conseil SARL");
            addKV(doc, "Période : ", "Novembre 2026");
            blank(doc);

            // 4-column table — Taux journalier header; no "DH" suffix on cells
            XWPFTable t = doc.createTable(2, 4);
            setCell(t, 0, 0, "Désignation");
            setCell(t, 0, 1, "Jours");
            setCell(t, 0, 2, "Taux journalier");
            setCell(t, 0, 3, "Montant HT");
            setCell(t, 1, 0, "Prestation de conseil");
            setCell(t, 1, 1, "19");
            setCell(t, 1, 2, "3 000,00");
            setCell(t, 1, 3, "57 000,00");

            blank(doc);
            addKV(doc, "Total HT : ",     "57 000,00 DH");
            addKV(doc, "TVA (20 %) : ",   "11 400,00 DH");
            addKV(doc, "Total TTC : ",    "68 400,00 DH");
            blank(doc);

            XWPFParagraph lettres = doc.createParagraph();
            lettres.createRun().setText(
                "Arrêtée la présente facture à la somme de : soixante-huit mille quatre cents dirhams.");

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    // ── templatify: take B, in-place replace values with {{tags}} ───────────

    /** Paragraph-level substitutions (longer / unique contexts win). */
    private static final Map<String, String> PARA_REPLACEMENTS = new LinkedHashMap<>() {{
        put("Facture n° : FAC-2026-0001",                 "Facture n° : {{numero_facture}}");
        put("Client : Atlas Conseil SARL",                "Client : {{client}}");
        put("Période : Novembre 2026",                    "Période : {{mois}}");
        put("Total HT : 57 000,00 DH",                    "Total HT : {{montant_ht}} DH");
        put("TVA (20 %) : 11 400,00 DH",                  "TVA ({{taux_tva}} %) : {{montant_tva}} DH");
        put("Total TTC : 68 400,00 DH",                   "Total TTC : {{montant_ttc}} DH");
        put("Arrêtée la présente facture à la somme de : soixante-huit mille quatre cents dirhams.",
            "Arrêtée la présente facture à la somme de : {{montant_en_lettres}}.");
    }};

    /** Table-cell whole-text substitutions. */
    private static final Map<String, String> CELL_REPLACEMENTS = new LinkedHashMap<>() {{
        put("19",         "{{jours}}");
        put("3 000,00",   "{{taux}}");
        put("57 000,00",  "{{montant_ht}}");
    }};

    /** Reads B, writes a byte-array with every dynamic value replaced by {{tag}}. */
    public static byte[] templatifyB(byte[] bBytes) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bBytes))) {
            for (XWPFParagraph p : doc.getParagraphs()) replaceInRuns(p.getRuns());
            for (XWPFTable t : doc.getTables()) {
                for (XWPFTableRow row : t.getRows()) {
                    for (XWPFTableCell cell : row.getTableCells()) {
                        String txt = cell.getText().trim();
                        if (CELL_REPLACEMENTS.containsKey(txt)) {
                            replaceCellTextKeepingStyle(cell, CELL_REPLACEMENTS.get(txt));
                        } else {
                            for (XWPFParagraph p : cell.getParagraphs()) replaceInRuns(p.getRuns());
                        }
                    }
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static void replaceInRuns(List<XWPFRun> runs) {
        for (XWPFRun r : runs) {
            String txt = r.getText(0);
            if (txt == null) continue;
            String replaced = txt;
            for (var e : PARA_REPLACEMENTS.entrySet()) {
                replaced = replaced.replace(e.getKey(), e.getValue());
            }
            if (!replaced.equals(txt)) r.setText(replaced, 0);
        }
    }

    private static void replaceCellTextKeepingStyle(XWPFTableCell cell, String newText) {
        List<XWPFParagraph> paras = cell.getParagraphs();
        if (paras.isEmpty()) {
            cell.addParagraph().createRun().setText(newText);
            return;
        }
        XWPFParagraph first = paras.get(0);
        List<XWPFRun> runs = first.getRuns();
        if (runs.isEmpty()) {
            first.createRun().setText(newText);
        } else {
            runs.get(0).setText(newText, 0);
            for (int i = runs.size() - 1; i > 0; i--) first.removeRun(i);
        }
        for (int i = paras.size() - 1; i > 0; i--) cell.removeParagraph(i);
    }

    // ── one-shot: commit B + template to the module's src/*/resources ───────

    /** Writes B_facture_attendue.docx (test fixture) and templates/facture.docx
     *  (main resource) to disk. Run from the module root. */
    public static void main(String[] args) throws Exception {
        byte[] b = buildB();
        Path bOut = Path.of("src/test/resources/fixtures/B_facture_attendue.docx");
        Files.createDirectories(bOut.getParent());
        Files.write(bOut, b);
        System.out.println("Wrote " + bOut.toAbsolutePath() + " (" + b.length + " bytes)");

        byte[] tpl = templatifyB(b);
        Path tplOut = Path.of("src/main/resources/templates/facture.docx");
        Files.createDirectories(tplOut.getParent());
        Files.write(tplOut, tpl);
        System.out.println("Wrote " + tplOut.toAbsolutePath() + " (" + tpl.length + " bytes)");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static void addKV(XWPFDocument doc, String prefix, String value) {
        XWPFParagraph p = doc.createParagraph();
        p.createRun().setText(prefix + value);
    }
    private static void blank(XWPFDocument doc) { doc.createParagraph().createRun().setText(""); }
    private static void setCell(XWPFTable t, int r, int c, String text) {
        XWPFTableCell cell = t.getRow(r).getCell(c);
        cell.removeParagraph(0);
        XWPFParagraph p = cell.addParagraph();
        p.createRun().setText(text);
    }
    private static byte[] simpleDoc(String... lines) throws IOException {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
