package io.docflow.api;

import io.docflow.api.doc.SourceDocument;
import io.docflow.api.doc.DocumentImpl;
import io.docflow.api.doc.Table;
import io.docflow.api.parse.Dates;
import io.docflow.api.parse.Numbers;
import io.docflow.api.read.DocxReader;
import io.docflow.api.read.PdfReader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class NumbersAndDocumentTest {

    @Test void frMA_narrowNBSP_thousandsAndCommaDecimal() {
        BigDecimal v = Numbers.parse("68 400,00", Locale.forLanguageTag("fr-MA"));
        assertThat(v).isEqualByComparingTo("68400.00");
    }

    @Test void enUS_commaThousandsDotDecimal() {
        assertThat(Numbers.parse("2,500.00", Locale.US)).isEqualByComparingTo("2500.00");
    }

    @Test void plainInteger() {
        assertThat(Numbers.parse("19", Locale.forLanguageTag("fr-MA"))).isEqualByComparingTo("19");
    }

    @Test void dates_isoAndFrench() {
        assertThat(Dates.parse("2026-11-30", Locale.FRENCH)).contains(LocalDate.of(2026, 11, 30));
        assertThat(Dates.parse("30/11/2026", Locale.FRENCH)).contains(LocalDate.of(2026, 11, 30));
    }

    @Test void document_valueAfter_findsLabelValue() {
        SourceDocument d = new DocumentImpl(List.of(
            "Client : Atlas Conseil SARL",
            "Nombre de jours : 19",
            "Taux journalier : 3000"
        ), List.of(), Locale.forLanguageTag("fr-MA"));
        assertThat(d.valueAfter("Nombre de jours")).contains("19");
        assertThat(d.valueAfter("Taux journalier")).contains("3000");
        assertThat(d.valueAfter("Client")).contains("Atlas Conseil SARL");
    }

    @Test void document_numberIn_findsFirstNumberInText() {
        SourceDocument d = new DocumentImpl(List.of(), List.of(), Locale.forLanguageTag("fr-MA"));
        assertThat(d.numberIn("...de 17JH du consultant...")).isEqualByComparingTo("17");
        assertThat(d.numberIn("2 500,00 DH")).isEqualByComparingTo("2500.00");
    }

    @Test void document_cell_accessesTable() {
        Table t = new Table(List.of(
            List.of("Numéro", "Date", "Montant"),
            List.of("FAC-001", "30/11/2026", "68 400,00")
        ));
        SourceDocument d = new DocumentImpl(List.of(), List.of(t), Locale.forLanguageTag("fr-MA"));
        assertThat(d.cell(0, 1, 2)).contains("68 400,00");
    }

    @Test void docxReader_readsParagraphsAndTables() throws Exception {
        byte[] docx = buildDocx();
        SourceDocument d = DocxReader.read(docx, Locale.forLanguageTag("fr-MA"));
        assertThat(d.allLines()).contains("Client : Atlas Conseil SARL", "Nombre de jours : 19");
        assertThat(d.allTables()).hasSize(1);
        assertThat(d.allTables().get(0).rows()).hasSize(2);
    }

    @Test void pdfReader_readsTextLines() throws Exception {
        byte[] pdf = buildPdf();
        SourceDocument d = PdfReader.read(pdf, Locale.forLanguageTag("fr-MA"));
        assertThat(d.allLines()).anyMatch(ln -> ln.contains("Nombre de jours : 19"));
    }

    private static byte[] buildDocx() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            doc.createParagraph().createRun().setText("Client : Atlas Conseil SARL");
            doc.createParagraph().createRun().setText("Nombre de jours : 19");
            var tbl = doc.createTable(2, 3);
            tbl.getRow(0).getCell(0).setText("Numéro");
            tbl.getRow(1).getCell(2).setText("68 400,00");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildPdf() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream s = new PDPageContentStream(doc, page)) {
                s.beginText();
                s.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                s.newLineAtOffset(50, 750);
                s.showText("Nombre de jours : 19");
                s.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }
}
