package io.docflow.engine.seq;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Per-mapping / per-prefix / per-year numbering, persisted in an H2 FILE
 * database under {@code data/} (JDBC URL is {@code jdbc:h2:file:...} —
 * absolute, never in-memory, never under {@code target/}).
 *
 * <p>Each allocated number is one row with primary key
 * {@code (mapping_id, prefix, yr, number)}. A number is only committed when
 * the caller-supplied writer side-effect (DOCX + PDF files, history row)
 * succeeds — see {@link #allocateAtomically}. If anything downstream fails,
 * the row is rolled back and the number stays free, so the next successful
 * render takes it. No gaps, no duplicates.
 */
@Component
public class H2SequenceStore {

    private static final Logger log = LoggerFactory.getLogger(H2SequenceStore.class);

    private final String jdbcUrl;

    public H2SequenceStore(@Value("${docflow.data-dir:./data}") String dataDir) throws Exception {
        Path dir = Path.of(dataDir).toAbsolutePath();
        Files.createDirectories(dir);
        this.jdbcUrl = "jdbc:h2:file:" + dir.resolve("sequences") + ";AUTO_SERVER=TRUE";
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement s = c.createStatement()) {
            s.execute("""
                CREATE TABLE IF NOT EXISTS seq_allocated (
                    mapping_id VARCHAR(100) NOT NULL,
                    prefix     VARCHAR(50)  NOT NULL,
                    yr         INT          NOT NULL,
                    number     INT          NOT NULL,
                    allocated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    PRIMARY KEY (mapping_id, prefix, yr, number)
                )
                """);
            migrateFromLegacyCounter(c);
        }
        log.info("H2 sequence store at {}", jdbcUrl);
        // Startup continuity check: any gaps left over from before the atomic
        // refactor (or an external DB edit) deserve a WARNING on boot.
        logContinuityGaps();
    }

    private static void migrateFromLegacyCounter(Connection c) throws SQLException {
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(
                 "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES "
               + "WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'SEQ'")) {
            if (!rs.next()) return;
        }
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT mapping_id, prefix, yr, counter FROM seq")) {
            try (PreparedStatement ins = c.prepareStatement(
                "MERGE INTO seq_allocated(mapping_id, prefix, yr, number) "
              + "KEY(mapping_id, prefix, yr, number) VALUES (?, ?, ?, ?)")) {
                while (rs.next()) {
                    String mid = rs.getString(1);
                    String pfx = rs.getString(2);
                    int yr = rs.getInt(3);
                    int max = rs.getInt(4);
                    for (int n = 1; n <= max; n++) {
                        ins.setString(1, mid); ins.setString(2, pfx);
                        ins.setInt(3, yr); ins.setInt(4, n);
                        ins.executeUpdate();
                    }
                }
            }
        }
        try (Statement s = c.createStatement()) { s.execute("DROP TABLE seq"); }
        log.info("Migrated legacy seq counter rows into seq_allocated");
    }

    /** Callback the atomic allocator hands the candidate number to. */
    @FunctionalInterface
    public interface Consumer {
        void accept(int number) throws Exception;
    }

    /**
     * Allocate the next free number for {@code (mapping_id, prefix, yr)} and
     * run {@code writer} with that number — all inside one transaction.
     * On any exception from {@code writer}, the transaction rolls back and
     * the number is NOT consumed. Preview callers MUST never touch this
     * method (use {@link #peek} instead).
     *
     * @return the committed number
     */
    public synchronized int allocateAtomically(String mappingId, String prefix, int yr,
                                               Consumer writer) throws Exception {
        Exception lastDupe = null;
        for (int attempt = 0; attempt < 16; attempt++) {
            try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "")) {
                c.setAutoCommit(false);
                c.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
                int next;
                try (PreparedStatement sel = c.prepareStatement(
                    "SELECT COALESCE(MAX(number), 0) + 1 FROM seq_allocated "
                  + "WHERE mapping_id=? AND prefix=? AND yr=?")) {
                    sel.setString(1, mappingId); sel.setString(2, prefix); sel.setInt(3, yr);
                    try (ResultSet rs = sel.executeQuery()) {
                        rs.next(); next = rs.getInt(1);
                    }
                }
                try (PreparedStatement ins = c.prepareStatement(
                    "INSERT INTO seq_allocated(mapping_id, prefix, yr, number) VALUES (?, ?, ?, ?)")) {
                    ins.setString(1, mappingId); ins.setString(2, prefix);
                    ins.setInt(3, yr); ins.setInt(4, next);
                    ins.executeUpdate();
                } catch (SQLException dup) {
                    // 23505 = duplicate PK — another JVM raced us (AUTO_SERVER + file DB can
                    // theoretically co-host writers). Retry with a bumped max.
                    if ("23505".equals(dup.getSQLState()) || dup.getErrorCode() == 23505) {
                        c.rollback();
                        lastDupe = dup;
                        continue;
                    }
                    c.rollback();
                    throw dup;
                }
                try {
                    writer.accept(next);
                } catch (Exception writerFailure) {
                    // Writer (file I/O, PDF conversion, history row) failed. Roll back the
                    // INSERT so the number remains free for the next render.
                    c.rollback();
                    throw writerFailure;
                }
                c.commit();
                return next;
            }
        }
        throw new RuntimeException("sequence allocation gave up after 16 retries", lastDupe);
    }

    /**
     * Seed {@code (mapping_id, prefix, yr)} so the next allocation will be
     * {@code lastIssued + 1}. Inserts rows for every missing number in
     * {@code 1..lastIssued}; never deletes, never regresses. If the series
     * already has {@code MAX >= lastIssued}, this is a no-op. Called at
     * startup from the per-mapping {@code sequence.<prefix>.start=…} setting.
     */
    public synchronized void seedUpTo(String mappingId, String prefix, int yr, int lastIssued) {
        if (lastIssued < 1) return;
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "")) {
            int current;
            try (PreparedStatement sel = c.prepareStatement(
                 "SELECT COALESCE(MAX(number), 0) FROM seq_allocated "
               + "WHERE mapping_id=? AND prefix=? AND yr=?")) {
                sel.setString(1, mappingId); sel.setString(2, prefix); sel.setInt(3, yr);
                try (ResultSet rs = sel.executeQuery()) { rs.next(); current = rs.getInt(1); }
            }
            if (current >= lastIssued) return;
            try (PreparedStatement ins = c.prepareStatement(
                "MERGE INTO seq_allocated(mapping_id, prefix, yr, number) "
              + "KEY(mapping_id, prefix, yr, number) VALUES (?, ?, ?, ?)")) {
                for (int n = 1; n <= lastIssued; n++) {
                    ins.setString(1, mappingId); ins.setString(2, prefix);
                    ins.setInt(3, yr); ins.setInt(4, n);
                    ins.executeUpdate();
                }
            }
            log.info("Seeded sequence mapping={} prefix={} year={} lastIssued={} (was {})",
                mappingId, prefix, yr, lastIssued, current);
        } catch (SQLException e) {
            log.warn("seedUpTo failed for mapping={} prefix={} year={}: {}",
                mappingId, prefix, yr, e.getMessage());
        }
    }

    /** Peek at the next value without consuming it (for the "(provisoire)" display). */
    public int peek(String mappingId, String prefix, int yr) {
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             PreparedStatement sel = c.prepareStatement(
                 "SELECT COALESCE(MAX(number), 0) + 1 FROM seq_allocated "
               + "WHERE mapping_id=? AND prefix=? AND yr=?")) {
            sel.setString(1, mappingId); sel.setString(2, prefix); sel.setInt(3, yr);
            try (ResultSet rs = sel.executeQuery()) {
                rs.next(); return rs.getInt(1);
            }
        } catch (Exception e) {
            return 1;
        }
    }

    /**
     * Report every (mapping_id, prefix, yr) triple whose allocated numbers
     * are not contiguous. A contiguous run has {@code max == count}.
     * Operators can diff this against the filesystem to spot burned numbers.
     */
    public List<Gap> findGaps() {
        List<Gap> gaps = new ArrayList<>();
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement s = c.createStatement();
             ResultSet triples = s.executeQuery(
                 "SELECT DISTINCT mapping_id, prefix, yr FROM seq_allocated "
               + "ORDER BY mapping_id, prefix, yr")) {
            while (triples.next()) {
                String mid = triples.getString(1);
                String pfx = triples.getString(2);
                int yr = triples.getInt(3);
                try (PreparedStatement q = c.prepareStatement(
                    "SELECT number FROM seq_allocated "
                  + "WHERE mapping_id=? AND prefix=? AND yr=? ORDER BY number");
                     var ignored = q) {
                    q.setString(1, mid); q.setString(2, pfx); q.setInt(3, yr);
                    try (ResultSet r = q.executeQuery()) {
                        int prev = 0;
                        List<Integer> missing = new ArrayList<>();
                        while (r.next()) {
                            int n = r.getInt(1);
                            for (int m = prev + 1; m < n; m++) missing.add(m);
                            prev = n;
                        }
                        if (!missing.isEmpty()) gaps.add(new Gap(mid, pfx, yr, missing));
                    }
                }
            }
        } catch (Exception e) {
            log.warn("findGaps failed", e);
        }
        return gaps;
    }

    private void logContinuityGaps() {
        List<Gap> gaps = findGaps();
        if (gaps.isEmpty()) return;
        for (Gap g : gaps) {
            log.warn("Sequence continuity gap for mapping={} prefix={} year={}: missing {}",
                g.mappingId(), g.prefix(), g.year(), g.missingNumbers());
        }
    }

    public record Gap(String mappingId, String prefix, int year, List<Integer> missingNumbers) {}
}
