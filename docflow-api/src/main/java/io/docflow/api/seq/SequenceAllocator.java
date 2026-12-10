package io.docflow.api.seq;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Per-prefix / per-year persistent counter. The counter file lives on the
 * host filesystem under {@code dataDir/sequences/<prefix>-<year>.txt} so a
 * restart doesn't reset numbering.
 *
 * <p>A single call to {@link #allocate} returns the next number AND bumps
 * the counter atomically — the caller is responsible for using that same
 * number for both DOCX and PDF of the same invoice (which is what
 * {@code docflow-starter}'s render endpoint does).</p>
 */
public final class SequenceAllocator {

    private final Path dataDir;

    public SequenceAllocator(Path dataDir) throws IOException {
        this.dataDir = dataDir;
        Files.createDirectories(dataDir.resolve("sequences"));
    }

    /** Peek at the next number without committing it. */
    public synchronized int peek(String prefix, int year) throws IOException {
        Path f = file(prefix, year);
        if (!Files.exists(f)) return 1;
        try { return Integer.parseInt(Files.readString(f).trim()) + 1; }
        catch (NumberFormatException e) { return 1; }
    }

    /** Allocate (and persist) the next sequence number. */
    public synchronized int allocate(String prefix, int year) throws IOException {
        int next = peek(prefix, year);
        Files.writeString(file(prefix, year), String.valueOf(next));
        return next;
    }

    /** Format a sequence number through a template:
     *  {@code "FAC-{yyyy}-{seq:4}"} + seq=3 → {@code "FAC-2026-0003"}. */
    public static String format(String template, int year, int seq) {
        String out = template
            .replace("{yyyy}", String.valueOf(year))
            .replace("{yy}",   String.format("%02d", year % 100))
            .replace("{seq}",  String.valueOf(seq));
        Matcher m = Pattern.compile("\\{seq:(\\d+)\\}").matcher(out);
        StringBuffer sb = new StringBuffer();
        while (m.find()) m.appendReplacement(sb,
            String.format("%0" + Integer.parseInt(m.group(1)) + "d", seq));
        m.appendTail(sb);
        return sb.toString();
    }

    public static int yearNow() { return LocalDate.now().getYear(); }

    private Path file(String prefix, int year) {
        return dataDir.resolve("sequences").resolve(prefix + "-" + year + ".txt");
    }
}
