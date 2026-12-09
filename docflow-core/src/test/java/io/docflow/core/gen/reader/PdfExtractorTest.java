package io.docflow.core.gen.reader;

import io.docflow.core.gen.model.FieldSource;
import io.docflow.core.gen.model.FieldType;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class PdfExtractorTest {

    @Test
    void extractSameLine_fromPdfTextLayer() throws Exception {
        byte[] pdfBytes = buildPdf("Nombre de jours : 19");
        ReaderDef def = new ReaderDef();
        def.setField("jours"); def.setLabel("Nombre de jours");
        def.setWhere(ReaderWhere.SAME_LINE); def.setType(FieldType.NUMBER);
        def.setSource(FieldSource.FROM_A);
        CustomerConfig config = new CustomerConfig();
        config.setReaders(List.of(def));
        ReadResult result = PdfExtractor.extract(pdfBytes, config);
        assertThat(result.scalars().get("jours")).isEqualTo(new BigDecimal("19"));
    }

    private byte[] buildPdf(String text) throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText(text);
                cs.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }
}
