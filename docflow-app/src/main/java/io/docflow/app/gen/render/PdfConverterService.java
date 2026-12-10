package io.docflow.app.gen.render;

import io.docflow.core.gen.render.GenPdfConverter;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Wraps {@link GenPdfConverter} with startup-time availability detection and
 * an optional {@code docflow.libreoffice.path} override. Exposes
 * {@link #isAvailable()} so {@code /api/v1/health} can report {@code pdf: true/false}.
 */
@Service
public class PdfConverterService {

    private static final Logger log = LoggerFactory.getLogger(PdfConverterService.class);

    @Value("${docflow.libreoffice.path:}")
    private String configuredPath;

    private volatile boolean available;
    private volatile String  resolvedPath;

    @PostConstruct
    void detect() {
        String candidate = configuredPath != null && !configuredPath.isBlank()
            ? configuredPath
            : findOnPath();
        if (candidate == null) {
            available = false;
            resolvedPath = null;
            log.warn("LibreOffice not found — PDF output disabled. "
                + "Install `libreoffice` on PATH or set `docflow.libreoffice.path`.");
            return;
        }
        if (isWorking(candidate)) {
            available = true;
            resolvedPath = candidate;
            log.info("LibreOffice detected at {} — PDF output enabled.", candidate);
        } else {
            available = false;
            resolvedPath = null;
            log.warn("LibreOffice path {} does not respond to --version — PDF output disabled.",
                candidate);
        }
    }

    public boolean isAvailable() { return available; }

    /** Converts DOCX bytes to PDF. Returns null when LibreOffice is unavailable. */
    public byte[] convert(byte[] docxBytes) throws IOException {
        if (!available) return null;
        return GenPdfConverter.convert(docxBytes);
    }

    private static String findOnPath() {
        for (String c : new String[]{"libreoffice", "soffice",
                                     "/usr/bin/libreoffice",
                                     "/usr/bin/soffice",
                                     "/usr/lib/libreoffice/program/soffice",
                                     "/Applications/LibreOffice.app/Contents/MacOS/soffice"}) {
            if (isWorking(c)) return c;
        }
        return null;
    }

    private static boolean isWorking(String candidate) {
        try {
            ProcessBuilder pb = new ProcessBuilder(candidate, "--version");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            return p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception ignored) { return false; }
    }
}
