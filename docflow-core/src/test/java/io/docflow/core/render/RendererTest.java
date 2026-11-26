package io.docflow.core.render;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RendererTest {

    // -------------------------------------------------------------------------
    // CsvRenderer
    // -------------------------------------------------------------------------

    @Test
    void csv_renders_headers_and_rows() throws Exception {
        Map<String, Object> r1 = new LinkedHashMap<>();
        r1.put("a", "hello");
        r1.put("b", "world");

        Map<String, Object> r2 = new LinkedHashMap<>();
        r2.put("a", "foo");
        r2.put("b", "bar");

        CsvRenderer renderer = new CsvRenderer();
        byte[] bytes = renderer.render(List.of(r1, r2));

        // Strip UTF-8 BOM if present
        String csv = stripBom(bytes);
        String[] lines = csv.split("\r\n");

        assertThat(lines).hasSize(3); // 1 header + 2 data rows
        assertThat(lines[0]).isEqualTo("a,b");
        assertThat(lines[1]).isEqualTo("hello,world");
        assertThat(lines[2]).isEqualTo("foo,bar");
    }

    @Test
    void csv_escapes_values_with_commas() throws Exception {
        Map<String, Object> r1 = new LinkedHashMap<>();
        r1.put("field", "value,with,commas");

        CsvRenderer renderer = new CsvRenderer();
        byte[] bytes = renderer.render(List.of(r1));

        String csv = stripBom(bytes);
        String[] lines = csv.split("\r\n");

        assertThat(lines).hasSize(2);
        assertThat(lines[1]).isEqualTo("\"value,with,commas\"");
    }

    @Test
    void csv_escapes_values_with_quotes() throws Exception {
        Map<String, Object> r1 = new LinkedHashMap<>();
        r1.put("field", "say \"hello\"");

        CsvRenderer renderer = new CsvRenderer();
        byte[] bytes = renderer.render(List.of(r1));

        String csv = stripBom(bytes);
        String[] lines = csv.split("\r\n");

        assertThat(lines).hasSize(2);
        assertThat(lines[1]).isEqualTo("\"say \"\"hello\"\"\"");
    }

    @Test
    void csv_handles_missing_keys() throws Exception {
        Map<String, Object> r1 = new LinkedHashMap<>();
        r1.put("a", "only-a");
        // r1 has no "b"

        Map<String, Object> r2 = new LinkedHashMap<>();
        r2.put("b", "only-b");
        // r2 has no "a"

        CsvRenderer renderer = new CsvRenderer();
        byte[] bytes = renderer.render(List.of(r1, r2));

        String csv = stripBom(bytes);
        String[] lines = csv.split("\r\n");

        assertThat(lines[0]).isEqualTo("a,b");
        assertThat(lines[1]).isEqualTo("only-a,");
        assertThat(lines[2]).isEqualTo(",only-b");
    }

    // -------------------------------------------------------------------------
    // JsonRenderer
    // -------------------------------------------------------------------------

    @Test
    void json_renders_array() throws Exception {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("key", "value");
        record.put("num", 42);

        JsonRenderer renderer = new JsonRenderer();
        byte[] bytes = renderer.render(List.of(record));

        // Must be valid JSON array with 1 element
        ObjectMapper mapper = new ObjectMapper();
        List<Map<String, Object>> parsed = mapper.readValue(bytes,
                new TypeReference<List<Map<String, Object>>>() {});

        assertThat(parsed).hasSize(1);
        assertThat(parsed.get(0)).containsEntry("key", "value");
        assertThat(parsed.get(0)).containsEntry("num", 42);
    }

    @Test
    void json_renders_empty_array() throws Exception {
        JsonRenderer renderer = new JsonRenderer();
        byte[] bytes = renderer.render(List.of());

        ObjectMapper mapper = new ObjectMapper();
        List<Map<String, Object>> parsed = mapper.readValue(bytes,
                new TypeReference<List<Map<String, Object>>>() {});

        assertThat(parsed).isEmpty();
    }

    // -------------------------------------------------------------------------
    // Helper
    // -------------------------------------------------------------------------

    private String stripBom(byte[] bytes) {
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
