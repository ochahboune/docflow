package io.docflow.api.read;

import io.docflow.api.doc.SourceDocument;
import io.docflow.api.doc.DocumentImpl;
import io.docflow.api.doc.Table;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Reads a text-PDF into a {@link SourceDocument}. Table extraction not supported. */
public final class PdfReader {

    private PdfReader() {}

    public static SourceDocument read(Path path) throws IOException { return read(path, Locale.forLanguageTag("fr-MA")); }

    public static SourceDocument read(Path path, Locale locale) throws IOException {
        return read(Files.readAllBytes(path), locale);
    }

    public static SourceDocument read(byte[] bytes, Locale locale) throws IOException {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(doc);
            List<String> lines = Arrays.asList(text.split("\\r?\\n", -1));
            return new DocumentImpl(List.copyOf(lines), List.<Table>of(), locale);
        }
    }
}
