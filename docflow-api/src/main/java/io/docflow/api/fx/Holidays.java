package io.docflow.api.fx;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

/**
 * Holiday calendar loader. Reads a simple line-based file: {@code YYYY-MM-DD}
 * (optionally followed by any text — anything after the date is a human-readable
 * label we ignore). Shipped default: {@code data/holidays-ma.yaml} (2026–2027).
 *
 * <p>Operators edit this file in {@code data\holidays-ma.yaml} to tailor the
 * calendar. We parse YAML lightly (no dependency needed): any line whose
 * trimmed start is a date is counted.</p>
 */
public final class Holidays {

    private Holidays() {}

    /** Load from a classpath resource. */
    public static Set<LocalDate> loadClasspath(String resourcePath) {
        try (InputStream in = Holidays.class.getResourceAsStream(resourcePath)) {
            if (in == null) return Set.of();
            return parse(new String(in.readAllBytes()));
        } catch (IOException e) { return Set.of(); }
    }

    /** Load from an on-disk file (returns empty if missing). */
    public static Set<LocalDate> load(Path file) {
        try { return Files.exists(file) ? parse(Files.readString(file)) : Set.of(); }
        catch (IOException e) { return Set.of(); }
    }

    public static Set<LocalDate> parse(String yamlText) {
        Set<LocalDate> out = new LinkedHashSet<>();
        java.util.regex.Pattern dateAtStart =
            java.util.regex.Pattern.compile("^(\\d{4}-\\d{2}-\\d{2})\\b");
        for (String line : yamlText.split("\\r?\\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            // Strip "- " prefix if present
            if (t.startsWith("-")) t = t.substring(1).trim();
            java.util.regex.Matcher m = dateAtStart.matcher(t);
            if (!m.find()) continue;
            try { out.add(LocalDate.parse(m.group(1))); } catch (Exception ignored) {}
        }
        return out;
    }
}
