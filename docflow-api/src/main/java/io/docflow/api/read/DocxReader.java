package io.docflow.api.read;

import io.docflow.api.doc.SourceDocument;
import io.docflow.api.doc.DocumentImpl;
import io.docflow.api.doc.Table;
import org.apache.poi.xwpf.usermodel.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Reads a DOCX file into a {@link SourceDocument}. */
public final class DocxReader {

    private DocxReader() {}

    public static SourceDocument read(Path path) throws IOException { return read(path, Locale.forLanguageTag("fr-MA")); }

    public static SourceDocument read(Path path, Locale locale) throws IOException {
        return read(Files.readAllBytes(path), locale);
    }

    public static SourceDocument read(byte[] bytes, Locale locale) throws IOException {
        List<String> lines = new ArrayList<>();
        List<Table>  tables = new ArrayList<>();
        try (InputStream in = new ByteArrayInputStream(bytes);
             XWPFDocument doc = new XWPFDocument(in)) {
            for (IBodyElement e : doc.getBodyElements()) {
                if (e instanceof XWPFParagraph p) {
                    lines.add(p.getText());
                } else if (e instanceof XWPFTable t) {
                    List<List<String>> rows = new ArrayList<>();
                    for (XWPFTableRow row : t.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell c : row.getTableCells()) cells.add(c.getText());
                        rows.add(cells);
                        // Also expose every cell as a line so valueAfter() still works on table-laid-out invoices
                        lines.addAll(cells);
                    }
                    tables.add(new Table(rows));
                }
            }
        }
        return new DocumentImpl(List.copyOf(lines), List.copyOf(tables), locale);
    }
}
