package io.docflow.core.render;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public class CsvRenderer implements RecordRenderer {

    private static final byte[] UTF8_BOM = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    @Override
    public String format() { return "csv"; }

    @Override
    public String contentType() { return "text/csv"; }

    @Override
    public String fileExtension() { return "csv"; }

    @Override
    public byte[] render(List<Map<String, Object>> records) throws RenderException {
        // Collect all keys (sorted) from union of all records
        Set<String> keySet = new TreeSet<>();
        for (Map<String, Object> record : records) {
            keySet.addAll(record.keySet());
        }
        List<String> headers = new ArrayList<>(keySet);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        // Write UTF-8 BOM for Excel compatibility
        try {
            baos.write(UTF8_BOM);
        } catch (IOException e) {
            throw new RenderException("Failed to write BOM", e);
        }

        try (Writer writer = new OutputStreamWriter(baos, StandardCharsets.UTF_8)) {
            // Write header row
            writer.write(buildRow(headers));

            // Write data rows
            for (Map<String, Object> record : records) {
                List<String> values = new ArrayList<>();
                for (String header : headers) {
                    Object val = record.get(header);
                    values.add(val == null ? "" : val.toString());
                }
                writer.write(buildRow(values));
            }
            writer.flush();
        } catch (IOException e) {
            throw new RenderException("Failed to render CSV", e);
        }

        return baos.toByteArray();
    }

    /**
     * RFC 4180: values containing comma, double-quote, or newline are enclosed in double-quotes.
     * Double-quotes inside values are escaped as two double-quotes.
     */
    private String buildRow(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(escape(values.get(i)));
        }
        sb.append("\r\n");
        return sb.toString();
    }

    private String escape(String value) {
        if (value == null) return "";
        boolean needsQuoting = value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r");
        if (!needsQuoting) return value;
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
