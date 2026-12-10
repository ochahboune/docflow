package io.docflow.api.render;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Converts DOCX bytes to PDF via LibreOffice headless. Returns {@code null}
 * when LibreOffice isn't available — DOCX output still works, PDF simply isn't
 * rendered. The library-level JODConverter wrap is deferred (works, but the
 * CLI path is already proven in production).
 */
public final class PdfConverter {

    private static final Logger log = LoggerFactory.getLogger(PdfConverter.class);

    private final String libreOfficePath;

    public PdfConverter() { this(null); }

    /** @param path explicit path to {@code soffice} binary; when null, the
     *  usual PATH candidates are tried. */
    public PdfConverter(String path) {
        this.libreOfficePath = path != null ? path : findOnPath();
    }

    public boolean isAvailable() { return libreOfficePath != null; }

    public byte[] convert(byte[] docxBytes) throws IOException {
        if (libreOfficePath == null) return null;
        Path tempDir = Files.createTempDirectory("docflow-pdf-");
        try {
            Path inputFile = tempDir.resolve(UUID.randomUUID() + ".docx");
            Files.write(inputFile, docxBytes);
            ProcessBuilder pb = new ProcessBuilder(
                libreOfficePath, "--headless", "--convert-to", "pdf",
                "--outdir", tempDir.toString(), inputFile.toString());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); return null; }
            String base = inputFile.getFileName().toString().replaceAll("\\.docx$", ".pdf");
            Path pdf = tempDir.resolve(base);
            if (!Files.exists(pdf)) return null;
            return Files.readAllBytes(pdf);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            try (var walk = Files.walk(tempDir)) {
                walk.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
            } catch (Exception ignored) {}
        }
    }

    private static String findOnPath() {
        for (String c : new String[]{
                "libreoffice", "soffice", "soffice.exe",
                "/usr/bin/soffice", "/usr/bin/libreoffice",
                "/usr/lib/libreoffice/program/soffice",
                "/Applications/LibreOffice.app/Contents/MacOS/soffice",
                "C:\\Program Files\\LibreOffice\\program\\soffice.exe",
                "C:\\Program Files (x86)\\LibreOffice\\program\\soffice.exe"}) {
            try {
                ProcessBuilder pb = new ProcessBuilder(c, "--version");
                pb.redirectErrorStream(true);
                Process p = pb.start();
                if (p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0) {
                    log.info("LibreOffice detected at {}", c);
                    return c;
                }
            } catch (Exception ignored) {}
        }
        log.warn("LibreOffice not found — PDF rendering disabled; install libreoffice or set docflow.libreoffice.path.");
        return null;
    }
}
