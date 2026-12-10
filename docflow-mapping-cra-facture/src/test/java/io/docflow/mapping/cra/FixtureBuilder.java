package io.docflow.mapping.cra;

import org.apache.poi.xwpf.usermodel.XWPFDocument;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Generates the three static DOCX fixtures used by MappingTest:
 * <ul>
 *   <li>{@code A_cra_novembre.docx} — the CRA input example</li>
 *   <li>{@code B_facture_attendue.docx} — the oracle (filled invoice)</li>
 *   <li>{@code templates/facture.docx} — the poi-tl template</li>
 * </ul>
 * Also writes {@code templates/facture.docx} into {@code src/main/resources}
 * so it gets packaged into the mapping jar. If the file already exists, this
 * is a no-op (so CI stays deterministic).
 */
public final class FixtureBuilder {

    private FixtureBuilder() {}

    public static byte[] craA() throws IOException {
        return docx(
            "CRA — Novembre 2026",
            "Client : Atlas Conseil SARL",
            "Mois : Novembre 2026",
            "Nombre de jours : 19",
            "Taux journalier : 3000"
        );
    }

    public static byte[] factureB() throws IOException {
        return docx(
            "Facture : FAC-2026-0001",
            "Date : 30/11/2026",
            "Client : Atlas Conseil SARL",
            "Nombre de jours : 19",
            "Taux journalier : 3 000,00 DH",
            "Taux TVA : 20,00",
            "Montant HT : 57 000,00 DH",
            "Montant TVA : 11 400,00 DH",
            "Montant TTC : 68 400,00 DH",
            "En lettres : soixante-huit mille quatre cents dirhams"
        );
    }

    public static byte[] template() throws IOException {
        return docx(
            "Facture : {{numero_facture}}",
            "Date : {{date_facture}}",
            "Client : {{client}}",
            "Nombre de jours : {{jours}}",
            "Taux journalier : {{taux}}",
            "Taux TVA : {{taux_tva}}",
            "Montant HT : {{montant_ht}}",
            "Montant TVA : {{montant_tva}}",
            "Montant TTC : {{montant_ttc}}",
            "En lettres : {{montant_en_lettres}}"
        );
    }

    /** Write {@code templates/facture.docx} into {@code src/main/resources} if absent. */
    public static void ensureResourceTemplate() throws IOException {
        Path res = Path.of("src/main/resources/templates/facture.docx");
        if (Files.exists(res)) return;
        Files.createDirectories(res.getParent());
        Files.write(res, template());
    }

    private static byte[] docx(String... lines) throws IOException {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
