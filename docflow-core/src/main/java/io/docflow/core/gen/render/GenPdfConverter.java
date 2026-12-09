package io.docflow.core.gen.render;

import java.io.*;
import java.nio.file.*;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Converts DOCX bytes to PDF via LibreOffice headless.
 * Returns null if LibreOffice is not installed (not an error).
 */
public final class GenPdfConverter {

    private GenPdfConverter() {}

    /**
     * Converts DOCX bytes to PDF via LibreOffice headless.
     * Returns null if LibreOffice is not installed (not an error).
     * Throws IOException only on a genuine conversion failure.
     */
    public static byte[] convert(byte[] docxBytes) throws IOException {
        String loPath = findLibreOffice();
        if (loPath == null) return null; // not installed, skip gracefully

        Path tempDir = Files.createTempDirectory("docflow-pdf-");
        try {
            Path inputFile = tempDir.resolve(UUID.randomUUID() + ".docx");
            Files.write(inputFile, docxBytes);

            ProcessBuilder pb = new ProcessBuilder(
                loPath, "--headless", "--convert-to", "pdf",
                "--outdir", tempDir.toString(),
                inputFile.toString()
            );
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            boolean finished = proc.waitFor(60, TimeUnit.SECONDS);
            if (!finished) { proc.destroyForcibly(); return null; }

            String baseName = inputFile.getFileName().toString()
                .replaceAll("\\.docx$", ".pdf");
            Path pdfFile = tempDir.resolve(baseName);
            if (!Files.exists(pdfFile)) return null;
            return Files.readAllBytes(pdfFile);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            // cleanup temp files
            try (var stream = Files.walk(tempDir)) {
                stream.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
            }
        }
    }

    private static String findLibreOffice() {
        String[] candidates = {
            "libreoffice",
            "/usr/bin/libreoffice",
            "/usr/lib/libreoffice/program/soffice",
            "/Applications/LibreOffice.app/Contents/MacOS/soffice",
            "C:\\Program Files\\LibreOffice\\program\\soffice.exe"
        };
        for (String candidate : candidates) {
            try {
                ProcessBuilder pb = new ProcessBuilder(candidate, "--version");
                pb.redirectErrorStream(true);
                Process p = pb.start();
                if (p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0) return candidate;
            } catch (Exception ignored) {}
        }
        return null;
    }
}
