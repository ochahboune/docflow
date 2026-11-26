package io.docflow.core.document;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;

/**
 * Extracts text from PDF using PDFBox text layer.
 */
public final class PdfTextExtractor {

    private static final Logger log = LoggerFactory.getLogger(PdfTextExtractor.class);
    private static final int MIN_TEXT_LAYER_CHARS = 200;

    private PdfTextExtractor() {}

    /**
     * Extract text from a PDF file.
     * Returns null if the text layer fails the sanity check (caller should use OCR).
     */
    public static DocumentText extract(File pdfFile) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdfFile)) {
            int pageCount = doc.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(doc);

            DocumentText dt = DocumentText.of(text.trim(),
                    DocumentText.TextSource.TEXT_LAYER, pageCount);
            if (!dt.isSane(MIN_TEXT_LAYER_CHARS)) {
                log.debug("PDF {} text layer failed sanity check ({} chars)",
                        pdfFile.getName(), text.length());
                return null;
            }
            return dt;
        }
    }

    /**
     * Extract raw text without sanity check (for testing).
     */
    public static String extractRaw(File pdfFile) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdfFile)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(doc).trim();
        }
    }
}
