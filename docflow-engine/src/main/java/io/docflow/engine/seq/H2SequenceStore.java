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
import java.sql.Statement;

/**
 * Per-mapping / per-prefix / per-yr numbering, persisted in an H2 file
 * database under {@code data\}. Every generation allocates ONE number for
 * both DOCX and PDF of the same invoice (the controllers pass the allocated
 * number into the TargetDto's {@code @Sequence} field).
 */
@Component
public class H2SequenceStore {

    private static final Logger log = LoggerFactory.getLogger(H2SequenceStore.class);

    private final String jdbcUrl;

    public H2SequenceStore(@Value("${docflow.data-dir:./data}") String dataDir) throws Exception {
        Path dir = Path.of(dataDir);
        Files.createDirectories(dir);
        this.jdbcUrl = "jdbc:h2:file:" + dir.resolve("sequences").toAbsolutePath() + ";AUTO_SERVER=TRUE";
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement s = c.createStatement()) {
            s.execute("""
                CREATE TABLE IF NOT EXISTS seq (
                    mapping_id VARCHAR(100) NOT NULL,
                    prefix     VARCHAR(50)  NOT NULL,
                    yr       INT          NOT NULL,
                    counter    INT          NOT NULL,
                    PRIMARY KEY (mapping_id, prefix, yr)
                )
                """);
        }
        log.info("H2 sequence store at {}", jdbcUrl);
    }

    /** Atomically allocate the next number for (mapping_id, prefix, yr). */
    public synchronized int allocate(String mappingId, String prefix, int yr) {
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "")) {
            c.setAutoCommit(false);
            try (PreparedStatement sel = c.prepareStatement(
                    "SELECT counter FROM seq WHERE mapping_id=? AND prefix=? AND yr=? FOR UPDATE")) {
                sel.setString(1, mappingId); sel.setString(2, prefix); sel.setInt(3, yr);
                try (ResultSet rs = sel.executeQuery()) {
                    if (rs.next()) {
                        int next = rs.getInt(1) + 1;
                        try (PreparedStatement upd = c.prepareStatement(
                                "UPDATE seq SET counter=? WHERE mapping_id=? AND prefix=? AND yr=?")) {
                            upd.setInt(1, next); upd.setString(2, mappingId);
                            upd.setString(3, prefix); upd.setInt(4, yr);
                            upd.executeUpdate();
                        }
                        c.commit();
                        return next;
                    }
                }
            }
            try (PreparedStatement ins = c.prepareStatement(
                    "INSERT INTO seq(mapping_id, prefix, yr, counter) VALUES (?, ?, ?, 1)")) {
                ins.setString(1, mappingId); ins.setString(2, prefix); ins.setInt(3, yr);
                ins.executeUpdate();
            }
            c.commit();
            return 1;
        } catch (Exception e) {
            throw new RuntimeException("sequence allocation failed", e);
        }
    }

    /** Peek at the next value without consuming it (for "(provisoire)" display). */
    public synchronized int peek(String mappingId, String prefix, int yr) {
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             PreparedStatement sel = c.prepareStatement(
                 "SELECT counter FROM seq WHERE mapping_id=? AND prefix=? AND yr=?")) {
            sel.setString(1, mappingId); sel.setString(2, prefix); sel.setInt(3, yr);
            try (ResultSet rs = sel.executeQuery()) {
                return rs.next() ? rs.getInt(1) + 1 : 1;
            }
        } catch (Exception e) {
            return 1;
        }
    }
}
