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

            DocumentText dt = DocumentText.of(joinSplitLetters(text.trim()),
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
     * Extract text from PDF bytes (e.g. from MultipartFile).
     * Returns null if the text layer fails the sanity check.
     */
    public static DocumentText extract(byte[] bytes) throws IOException {
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(bytes)) {
            int pageCount = doc.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(doc);
            DocumentText dt = DocumentText.of(joinSplitLetters(text.trim()),
                    DocumentText.TextSource.TEXT_LAYER, pageCount);
            if (!dt.isSane(MIN_TEXT_LAYER_CHARS)) {
                log.debug("PDF bytes text layer failed sanity check ({} chars)", text.length());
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
            return joinSplitLetters(stripper.getText(doc).trim());
        }
    }

    /**
     * Fix font-kerning artefacts where a single uppercase letter is separated from the rest
     * of its word by 2–4 spaces: "F  actuurnummer" → "Factuurnummer".
     * Only joins when the uppercase letter is NOT preceded by another uppercase letter
     * (so abbreviations like "BTW" are left intact).
     */
    static String joinSplitLetters(String text) {
        String[] lines = text.split("\n", -1);
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines[i].replaceAll("(?<![A-Z])([A-Z]) {2,4}([a-z])", "$1$2"));
        }
        return sb.toString();
    }
}
