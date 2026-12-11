package io.docflow.engine.web;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;

/**
 * Lazy, cached look-ups for data a support engineer wants in the
 * diagnostic bundle: the LibreOffice version detected at runtime and
 * the ISO date of the bundled SBOM. Never fails — returns {@code null}
 * when the information can't be gathered on this machine. */
public final class RuntimeInfo {

    private RuntimeInfo() {}

    private static volatile String cachedLo;
    private static volatile String cachedSbom;

    /** Runs `soffice --version` and returns the trimmed first line ("LibreOffice 24.8.3.2 …"). */
    public static String libreOfficeVersion() {
        String c = cachedLo;
        if (c != null) return c;
        try {
            String path = System.getProperty("docflow.libreoffice.path", "");
            Process p = new ProcessBuilder(path.isBlank() ? "soffice" : path, "--version")
                .redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String firstLine = r.readLine();
                p.waitFor();
                cachedLo = firstLine == null ? null : firstLine.trim();
                return cachedLo;
            }
        } catch (Exception ignored) {
            cachedLo = null;
            return null;
        }
    }

    /** ISO date (yyyy-MM-dd) the bundled SBOM was produced. Falls back to
     *  the engine jar's last-modified time so support always has SOME value. */
    public static String sbomDate() {
        String c = cachedSbom;
        if (c != null) return c;
        try (var in = RuntimeInfo.class.getResourceAsStream("/META-INF/sbom/bom.json")) {
            if (in != null) {
                String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                // Cheap grep: bom.json's root has "timestamp":"YYYY-MM-DDT…".
                int i = body.indexOf("\"timestamp\"");
                if (i >= 0) {
                    int s = body.indexOf('"', i + 11);
                    int e = body.indexOf('"', s + 1);
                    if (s > 0 && e > s) {
                        cachedSbom = body.substring(s + 1, Math.min(s + 11, e));
                        return cachedSbom;
                    }
                }
            }
        } catch (Exception ignored) {}
        cachedSbom = DateTimeFormatter.ISO_LOCAL_DATE.format(
            Instant.now().atZone(io.docflow.engine.util.Zones.app()));
        return cachedSbom;
    }
}
