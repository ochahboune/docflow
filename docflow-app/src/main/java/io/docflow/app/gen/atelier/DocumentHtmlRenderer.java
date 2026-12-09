package io.docflow.app.gen.atelier;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.*;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.List;

/**
 * Converts DOCX or PDF bytes to clickable HTML for the browser display.
 */
public final class DocumentHtmlRenderer {

    private DocumentHtmlRenderer() {}

    /**
     * Renders a DOCX as HTML. Each text run becomes a clickable span.
     */
    public static String renderDocx(byte[] docxBytes) throws Exception {
        StringBuilder html = new StringBuilder("<div class=\"doc-view\">");
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docxBytes))) {
            int lineIdx = 0;
            for (XWPFParagraph p : doc.getParagraphs()) {
                String lineText = p.getText();
                if (lineText.isBlank()) {
                    html.append("<p class=\"doc-para empty\"></p>");
                    continue;
                }
                html.append("<p class=\"doc-para\" data-line=\"").append(lineIdx).append("\">");
                // Tokenize by whitespace, make each token clickable
                String[] tokens = lineText.split("(?<=\\s)(?=\\S)|(?<=\\S)(?=\\s)");
                for (String token : tokens) {
                    String escaped = escapeHtml(token);
                    if (token.isBlank()) {
                        html.append(escaped);
                    } else {
                        html.append("<span class=\"doc-span\" ")
                            .append("data-line=\"").append(lineIdx).append("\" ")
                            .append("data-text=\"").append(escapeHtml(token.trim())).append("\" ")
                            .append("data-linetext=\"").append(escapeHtml(lineText)).append("\" ")
                            .append("onclick=\"handleDocSpanClick(this)\">")
                            .append(escaped)
                            .append("</span>");
                    }
                }
                html.append("</p>");
                lineIdx++;
            }
            // Tables
            for (XWPFTable table : doc.getTables()) {
                html.append("<table class=\"doc-table\">");
                for (XWPFTableRow row : table.getRows()) {
                    html.append("<tr>");
                    for (XWPFTableCell cell : row.getTableCells()) {
                        String cellText = cell.getText();
                        html.append("<td class=\"doc-cell\" ")
                            .append("data-text=\"").append(escapeHtml(cellText)).append("\" ")
                            .append("onclick=\"handleDocSpanClick(this)\">")
                            .append(escapeHtml(cellText))
                            .append("</td>");
                    }
                    html.append("</tr>");
                }
                html.append("</table>");
            }
        }
        html.append("</div>");
        return html.toString();
    }

    /**
     * Renders a PDF as clickable HTML using PDFBox text extraction.
     */
    public static String renderPdf(byte[] pdfBytes) throws Exception {
        List<String> lines;
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(doc).trim();
            lines = Arrays.asList(text.split("\n", -1));
        }

        StringBuilder html = new StringBuilder("<div class=\"doc-view\">");
        int lineIdx = 0;
        for (String line : lines) {
            if (line.isBlank()) {
                html.append("<p class=\"doc-para empty\"></p>");
                continue;
            }
            html.append("<p class=\"doc-para\" data-line=\"").append(lineIdx).append("\">");
            String[] tokens = line.split("(?<=\\s)(?=\\S)|(?<=\\S)(?=\\s)");
            for (String token : tokens) {
                String escaped = escapeHtml(token);
                if (token.isBlank()) {
                    html.append(escaped);
                } else {
                    html.append("<span class=\"doc-span\" ")
                        .append("data-line=\"").append(lineIdx).append("\" ")
                        .append("data-text=\"").append(escapeHtml(token.trim())).append("\" ")
                        .append("data-linetext=\"").append(escapeHtml(line)).append("\" ")
                        .append("onclick=\"handleDocSpanClick(this)\">")
                        .append(escaped)
                        .append("</span>");
                }
            }
            html.append("</p>");
            lineIdx++;
        }
        html.append("</div>");
        return html.toString();
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
