package io.docflow.app.render;

import io.docflow.core.render.RecordRenderer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

public class PdfRenderer implements RecordRenderer {

    @Override
    public String format() { return "pdf"; }

    @Override
    public String contentType() { return "application/pdf"; }

    @Override
    public String fileExtension() { return "pdf"; }

    @Override
    public byte[] render(List<Map<String, Object>> records) throws RenderException {
        try (PDDocument doc = new PDDocument()) {
            if (records.isEmpty()) {
                doc.addPage(new PDPage(PDRectangle.A4));
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                doc.save(out);
                return out.toByteArray();
            }

            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDType1Font boldFont = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

            for (Map<String, Object> record : records) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);

                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    float y = page.getMediaBox().getHeight() - 50;
                    float x = 50;
                    float leading = 16;

                    cs.beginText();
                    cs.setFont(boldFont, 11);
                    cs.newLineAtOffset(x, y);
                    cs.showText("Docflow Export");
                    cs.endText();
                    y -= leading * 2;

                    for (Map.Entry<String, Object> entry : record.entrySet()) {
                        if (y < 50) break;
                        String line = entry.getKey() + ": " +
                            (entry.getValue() != null ? entry.getValue().toString() : "");
                        if (line.length() > 90) line = line.substring(0, 87) + "...";
                        cs.beginText();
                        cs.setFont(font, 10);
                        cs.newLineAtOffset(x, y);
                        cs.showText(line);
                        cs.endText();
                        y -= leading;
                    }
                }
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RenderException("PDF rendering failed: " + e.getMessage(), e);
        }
    }
}
