package io.docflow.engine.upgrade;

import io.docflow.engine.backup.BackupService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;

/**
 * Lightweight migration guard without the full Flyway dependency.
 *
 * <p>Semantics:</p>
 * <ul>
 *   <li>Engine declares its own schema version via {@link #ENGINE_SCHEMA_VERSION}.</li>
 *   <li>At boot we read the existing {@code docflow_schema_version.version}
 *       field (seeded to 1 on a fresh DB). If the DB's version is
 *       <em>greater</em> than the engine's, we refuse to start — a newer
 *       engine wrote that row; downgrading in place would corrupt data.</li>
 *   <li>If equal, boot proceeds.</li>
 *   <li>If less, we take an automatic backup (so a bad migration can be
 *       rolled back), apply the gap via the schema migrations table, and
 *       bump the version.</li>
 * </ul>
 *
 * <p>Migrations themselves are additive and idempotent, applied by
 * {@link io.docflow.engine.docs.DocumentStore} on construction. This guard
 * is the version gate on top.</p>
 */
@Component
public class SchemaGuard {

    private static final Logger log = LoggerFactory.getLogger(SchemaGuard.class);

    /** Bump whenever a schema-breaking change ships. */
    public static final int ENGINE_SCHEMA_VERSION = 2;

    private final String        jdbcUrl;
    private final BackupService backup;

    public SchemaGuard(
            @Value("${docflow.data-dir:./data}") String dataDir,
            BackupService backup) throws Exception {
        Path data = Path.of(dataDir).toAbsolutePath();
        Files.createDirectories(data);
        this.jdbcUrl = "jdbc:h2:file:" + data.resolve("sequences") + ";AUTO_SERVER=TRUE";
        this.backup = backup;
        var t = io.docflow.engine.StartupTimings.start("schema-guard");
        try { enforce(); } finally { t.done(); }
    }

    private void enforce() throws Exception {
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS docflow_schema_version ("
                   + "  single_row_id INT PRIMARY KEY, version INT NOT NULL)");
            int current;
            try (ResultSet rs = s.executeQuery(
                "SELECT version FROM docflow_schema_version WHERE single_row_id = 1")) {
                current = rs.next() ? rs.getInt(1) : 0;
            }
            if (current == 0) {
                s.execute("INSERT INTO docflow_schema_version (single_row_id, version) VALUES (1, "
                        + ENGINE_SCHEMA_VERSION + ")");
                log.info("Schema version seeded to {}.", ENGINE_SCHEMA_VERSION);
                return;
            }
            if (current > ENGINE_SCHEMA_VERSION) {
                throw new IllegalStateException(
                    "Base de données version " + current + " incompatible avec "
                  + "le moteur v" + ENGINE_SCHEMA_VERSION + " (plus ancienne). "
                  + "Mettez à jour Docflow ou restaurez une sauvegarde antérieure.");
            }
            if (current < ENGINE_SCHEMA_VERSION) {
                log.info("Schema upgrade {} → {}: taking automatic backup first.",
                    current, ENGINE_SCHEMA_VERSION);
                try { backup.takeBackup("pre-migration-v" + current); }
                catch (Exception bkFail) {
                    throw new IllegalStateException(
                        "Impossible de sauvegarder avant migration — annulation. "
                      + "Cause : " + bkFail.getMessage(), bkFail);
                }
                // Future per-version migrations plug in here. v1 → v2 is
                // additive (new columns via ALTER TABLE), applied by
                // DocumentStore's constructor.
                try (PreparedStatement bump = c.prepareStatement(
                    "UPDATE docflow_schema_version SET version = ? WHERE single_row_id = 1")) {
                    bump.setInt(1, ENGINE_SCHEMA_VERSION);
                    bump.executeUpdate();
                }
                log.info("Schema upgraded to v{}.", ENGINE_SCHEMA_VERSION);
            }
        }
    }
}
