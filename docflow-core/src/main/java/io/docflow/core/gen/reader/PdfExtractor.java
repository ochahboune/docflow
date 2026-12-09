package io.docflow.core.gen.reader;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.util.*;

/**
 * Extracts field values from a PDF document using label-based rules.
 * Uses PDFBox text layer directly (no sanity check needed for extraction).
 */
public final class PdfExtractor {

    private PdfExtractor() {}

    public static ReadResult extract(byte[] pdfBytes, CustomerConfig config) throws Exception {
        List<String> lines = extractLines(pdfBytes);
        Map<String, Object> scalars = LabelExtractor.extract(lines, config.getReaders());
        // PDF collection extraction (table-based) is out of scope for Phase 2
        return new ReadResult(scalars, Map.of());
    }

    private static List<String> extractLines(byte[] pdfBytes) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(doc).trim();
            return Arrays.asList(text.split("\n", -1));
        }
    }
}
