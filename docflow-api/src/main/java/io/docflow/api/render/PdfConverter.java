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
import java.util.concurrent.locks.ReentrantLock;

/**
 * Converts DOCX bytes to PDF via LibreOffice headless.
 *
 * <p><b>Startup cost: zero.</b> The constructor only records a file path;
 * it does NOT spawn {@code soffice --version} to validate it (that probe
 * alone was eating up to 45 s on cold Windows). Detection is a plain
 * {@code Files.exists} check — if the path points at a real file, PDF
 * rendering is considered <em>available</em>. The actual warm-up (first
 * conversion, which does spawn soffice and incurs a ~2 s initial cost)
 * is performed lazily by the first caller.</p>
 *
 * <p>{@link #state} exposes three values for {@code /health}:
 * {@code AVAILABLE} (configured path exists on disk, never tried yet or
 * last conversion worked), {@code WARMING} (first conversion is running
 * right now), {@code UNAVAILABLE} (no path, or path did not resolve to a
 * runnable binary). "Warming" is only observable briefly on the first
 * PDF request — subsequent requests report AVAILABLE.</p>
 */
public final class PdfConverter {

    private static final Logger log = LoggerFactory.getLogger(PdfConverter.class);

    public enum State { AVAILABLE, WARMING, UNAVAILABLE }

    private final String libreOfficePath;
    private volatile State state;
    private final ReentrantLock warmLock = new ReentrantLock();

    public PdfConverter() { this(null); }

    /** @param path explicit path to {@code soffice} binary. When null or
     *  blank, PDF rendering is unavailable. No PATH-wide probe — the
     *  bundle's {@code resolveBundlePaths} is responsible for passing
     *  the right path, and for bundles without LibreOffice the engine
     *  just serves DOCX only. */
    public PdfConverter(String path) {
        this.libreOfficePath = (path != null && !path.isBlank() && Files.exists(Path.of(path)))
            ? path : null;
        this.state = this.libreOfficePath != null ? State.AVAILABLE : State.UNAVAILABLE;
        if (this.libreOfficePath != null) {
            log.info("LibreOffice path configured: {} (soffice will warm up on first PDF request)",
                this.libreOfficePath);
        }
    }

    /** True when a configured soffice binary exists on disk. Independent
     *  of whether it has actually been spawned yet. */
    public boolean isAvailable() { return libreOfficePath != null; }

    /** Current state as reported on {@code /health}. */
    public State state() { return state; }

    public byte[] convert(byte[] docxBytes) throws IOException {
        if (libreOfficePath == null) return null;
        // The very first conversion flips to WARMING so a concurrent
        // /health call reports it accurately. Subsequent calls stay
        // AVAILABLE throughout.
        boolean isFirst = (state == State.AVAILABLE) && warmLock.tryLock();
        if (isFirst) {
            try {
                state = State.WARMING;
                try {
                    return doConvert(docxBytes);
                } finally {
                    state = (libreOfficePath != null) ? State.AVAILABLE : State.UNAVAILABLE;
                }
            } finally {
                warmLock.unlock();
            }
        }
        return doConvert(docxBytes);
    }

    private byte[] doConvert(byte[] docxBytes) throws IOException {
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
}
