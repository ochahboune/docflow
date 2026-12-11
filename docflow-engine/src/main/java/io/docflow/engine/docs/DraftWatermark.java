package io.docflow.engine.docs;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/** BROUILLON overlay for drafts. DOCX gets a visible banner paragraph at the
 *  very top of the body; PDF gets a big diagonal gray watermark on every page. */
public final class DraftWatermark {

    private DraftWatermark() {}

    /** Prepend a single highlighted paragraph:
     *  "BROUILLON — document non émis · ne pas transmettre". */
    public static byte[] applyDocx(byte[] docxBytes) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docxBytes));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph p = doc.insertNewParagraph(doc.createParagraph().getCTP().newCursor());
            // Remove the dummy paragraph the above createParagraph() leaves behind.
            doc.removeBodyElement(doc.getPosOfParagraph(doc.getParagraphs().get(doc.getParagraphs().size() - 1)));
            p.setAlignment(ParagraphAlignment.CENTER);
            XWPFRun r = p.createRun();
            r.setBold(true);
            r.setFontSize(14);
            r.setColor("B45309");
            r.setText("BROUILLON — document non émis · ne pas transmettre");
            doc.write(out);
            return out.toByteArray();
        }
    }

    /** Big diagonal "BROUILLON" stamp on every page, ~0.15 opacity gray. */
    public static byte[] applyPdf(byte[] pdfBytes) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdfBytes);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setNonStrokingAlphaConstant(0.17f);
            gs.setStrokingAlphaConstant(0.17f);
            for (PDPage page : doc.getPages()) {
                float w = page.getMediaBox().getWidth();
                float h = page.getMediaBox().getHeight();
                try (PDPageContentStream cs = new PDPageContentStream(
                        doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                    cs.setGraphicsStateParameters(gs);
                    cs.setNonStrokingColor(0.55f, 0.55f, 0.55f);
                    cs.beginText();
                    cs.setFont(font, 120);
                    // Rotate 35° around the page center.
                    double rad = Math.toRadians(35);
                    float cx = w / 2f, cy = h / 2f;
                    float dx = (float) (-font.getStringWidth("BROUILLON") / 1000f * 120 / 2f);
                    float dy = -40f;
                    cs.setTextMatrix(new org.apache.pdfbox.util.Matrix(
                        (float) Math.cos(rad), (float) Math.sin(rad),
                        (float) -Math.sin(rad), (float) Math.cos(rad),
                        cx + dx, cy + dy));
                    cs.showText("BROUILLON");
                    cs.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
