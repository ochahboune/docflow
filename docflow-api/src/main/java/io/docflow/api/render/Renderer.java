package io.docflow.api.render;

import com.deepoove.poi.XWPFTemplate;
import com.deepoove.poi.config.Configure;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Fills a DOCX template with any record / POJO. Unknown {@code {{tag}}}s in the
 * template — or a TargetDto field that has no matching {@code {{tag}}} — fail
 * loud so operators learn at Tester time, not in front of a client.
 */
public final class Renderer {

    private Renderer() {}

    /** Reads {@code templatePath}, substitutes every {@code {{name}}} with
     *  the matching record-component / getter / field on {@code target},
     *  returns the rendered DOCX bytes. */
    public static byte[] renderDocx(Path templatePath, Object target) throws IOException {
        byte[] bytes = Files.readAllBytes(templatePath);
        return renderDocx(bytes, target);
    }

    public static byte[] renderDocx(byte[] templateBytes, Object target) throws IOException {
        Map<String, Object> values = fieldsAsMap(target);
        validateTemplate(templateBytes, values);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFTemplate tpl = XWPFTemplate.compile(
                new ByteArrayInputStream(templateBytes), Configure.createDefault());
            tpl.render(values);
            tpl.write(out);
            tpl.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new IOException("Render failed: " + e.getMessage(), e);
        }
    }

    /** Reads every record component (or public getter) of {@code target} into
     *  a {@code {name -> value}} map suitable for poi-tl, honouring @Format. */
    public static Map<String, Object> fieldsAsMap(Object target) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (target == null) return out;
        Class<?> cls = target.getClass();
        if (cls.isRecord()) {
            for (RecordComponent rc : cls.getRecordComponents()) {
                try {
                    Object v = rc.getAccessor().invoke(target);
                    io.docflow.api.Format fmt = rc.getAnnotation(io.docflow.api.Format.class);
                    out.put(rc.getName(), stringify(v, fmt == null ? null : fmt.value()));
                } catch (ReflectiveOperationException e) {
                    throw new RuntimeException("Reading record component " + rc.getName(), e);
                }
            }
        } else {
            for (Method m : cls.getMethods()) {
                if (m.getParameterCount() != 0) continue;
                String name = m.getName();
                if (name.equals("getClass")) continue;
                if (name.startsWith("get") && name.length() > 3) {
                    String key = Character.toLowerCase(name.charAt(3)) + name.substring(4);
                    try { out.put(key, stringify(m.invoke(target), null)); }
                    catch (ReflectiveOperationException ignored) {}
                }
            }
        }
        return out;
    }

    /** Fails if the template references a {@code {{tag}}} with no matching key. */
    private static void validateTemplate(byte[] templateBytes, Map<String, Object> values) throws IOException {
        String text = extractText(templateBytes);
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("\\{\\{([a-zA-Z_][a-zA-Z_0-9]*)\\}\\}").matcher(text);
        java.util.Set<String> missing = new java.util.LinkedHashSet<>();
        while (m.find()) {
            String key = m.group(1);
            if (!values.containsKey(key)) missing.add(key);
        }
        if (!missing.isEmpty()) {
            throw new IOException("Template has {{tags}} with no value on target: " + missing);
        }
    }

    private static String extractText(byte[] bytes) throws IOException {
        try (org.apache.poi.xwpf.usermodel.XWPFDocument doc =
                new org.apache.poi.xwpf.usermodel.XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder sb = new StringBuilder();
            for (var p : doc.getParagraphs()) sb.append(p.getText()).append('\n');
            for (var t : doc.getTables())
                for (var r : t.getRows())
                    for (var c : r.getTableCells())
                        sb.append(c.getText()).append('\n');
            return sb.toString();
        }
    }

    private static String stringify(Object v, String format) {
        if (v == null) return "";
        if (v instanceof java.math.BigDecimal bd) {
            java.util.Locale frMA = java.util.Locale.forLanguageTag("fr-MA");
            if (format != null && !format.isBlank()) {
                return io.docflow.api.parse.Numbers.formatPattern(bd, format, frMA);
            }
            return io.docflow.api.parse.Numbers.format(bd, 2, frMA);
        }
        return v.toString();
    }
}
