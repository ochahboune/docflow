package io.docflow.mapping.cra;

import org.apache.poi.xwpf.usermodel.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Generates the three static DOCX fixtures:
 * <ul>
 *   <li>{@code A_cra_novembre.docx} — CRA input</li>
 *   <li>{@code B_facture_attendue.docx} — oracle with full invoice layout
 *       (FACTURE title, Facture n°, Client, Période, 4-col table,
 *       Total HT/TVA/TTC, "Arrêtée la présente facture…")</li>
 *   <li>{@code templates/facture.docx} — same layout with {{tags}}</li>
 * </ul>
 */
public final class FixtureBuilder {

    private FixtureBuilder() {}

    public static byte[] craA() throws IOException {
        return simpleDoc(
            "CRA — Novembre 2026",
            "Client : Atlas Conseil SARL",
            "Mois : Novembre 2026",
            "Nombre de jours : 19",
            "Taux journalier : 3000"
        );
    }

    private static final Map<String, String> TEMPLATE_VARS = new LinkedHashMap<>() {{
        put("numero_facture",     "{{numero_facture}}");
        put("date_facture",       "{{date_facture}}");
        put("client",             "{{client}}");
        put("mois",               "{{mois}}");
        put("jours",              "{{jours}}");
        put("taux",               "{{taux}}");
        put("taux_tva",           "{{taux_tva}}");
        put("montant_ht",         "{{montant_ht}}");
        put("montant_tva",        "{{montant_tva}}");
        put("montant_ttc",        "{{montant_ttc}}");
        put("montant_en_lettres", "{{montant_en_lettres}}");
    }};

    private static final Map<String, String> B_VARS = new LinkedHashMap<>() {{
        put("numero_facture",     "FAC-2026-0001");
        put("date_facture",       "30/11/2026");
        put("client",             "Atlas Conseil SARL");
        put("mois",               "Novembre 2026");
        put("jours",              "19");
        put("taux",               "3 000,00 DH");
        put("taux_tva",           "20");
        put("montant_ht",         "57 000,00 DH");
        put("montant_tva",        "11 400,00 DH");
        put("montant_ttc",        "68 400,00 DH");
        put("montant_en_lettres", "soixante-huit mille quatre cents dirhams");
    }};

    public static byte[] template() throws IOException { return invoice(TEMPLATE_VARS); }
    public static byte[] factureB() throws IOException { return invoice(B_VARS); }

    private static byte[] invoice(Map<String, String> v) throws IOException {
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFParagraph title = doc.createParagraph();
            title.setAlignment(ParagraphAlignment.CENTER);
            XWPFRun titleRun = title.createRun();
            titleRun.setBold(true);
            titleRun.setFontSize(18);
            titleRun.setText("FACTURE");

            addKV(doc, "Facture n° : ", v.get("numero_facture"));
            addKV(doc, "Date : ",        v.get("date_facture"));
            blank(doc);
            addKV(doc, "Client : ",  v.get("client"));
            addKV(doc, "Période : ", v.get("mois"));
            blank(doc);

            XWPFTable t = doc.createTable(2, 4);
            setCell(t, 0, 0, "Désignation");
            setCell(t, 0, 1, "Jours");
            setCell(t, 0, 2, "Taux");
            setCell(t, 0, 3, "Montant HT");
            setCell(t, 1, 0, "Prestation mensuelle");
            setCell(t, 1, 1, v.get("jours"));
            setCell(t, 1, 2, v.get("taux"));
            setCell(t, 1, 3, v.get("montant_ht"));

            blank(doc);
            addKV(doc, "Total HT : ", v.get("montant_ht"));
            addKV(doc, "TVA (" + v.get("taux_tva") + " %) : ", v.get("montant_tva"));
            addKV(doc, "Total TTC : ", v.get("montant_ttc"));
            blank(doc);

            XWPFParagraph lettres = doc.createParagraph();
            lettres.createRun().setText("Arrêtée la présente facture à la somme de : "
                + v.get("montant_en_lettres") + ".");

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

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

    /** Overwrite {@code src/main/resources/templates/facture.docx} with the fresh layout. */
    public static void ensureResourceTemplate() throws IOException {
        Path res = Path.of("src/main/resources/templates/facture.docx");
        Files.createDirectories(res.getParent());
        Files.write(res, template());
    }
}
