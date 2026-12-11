package io.docflow.engine.docs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/**
 * Persistent store for every {@link Document} the engine produces — drafts,
 * issued invoices, and cancellation avoirs. Lives in the same H2 file as
 * the sequence store so one transaction can both allocate a number AND
 * stamp the document row atomically. Nothing ever deleted except
 * {@code BROUILLON} rows (and even then we keep issued/cancelled data).
 */
@Component
public class DocumentStore {

    private static final Logger log = LoggerFactory.getLogger(DocumentStore.class);

    public enum Status { BROUILLON, EMISE, ANNULEE }

    public record Document(
        String id,
        String mappingId,
        Status status,
        String numero,          // null for BROUILLON
        String prefix,          // "FAC" | "AV" | null
        Integer year,
        Integer seqNumber,
        String client,
        String periode,
        BigDecimal montantHt,
        BigDecimal montantTva,
        BigDecimal montantTtc,
        String referencesId,    // doc id of the invoice this avoir cancels
        String referencesNumero,// numero of the referenced invoice
        String inputsJson,
        String sourceAB64,      // legacy — populated only for single-source drafts migrated from < v2
        String sourceName,      // legacy — same
        String sourcesJson,     // {"role": {"base64": "…", "filename": "…"}} — authoritative since v2
        String docxPath,
        String pdfPath,
        String docxSha256,      // hex SHA-256 of the DOCX bytes AT ISSUE; null for drafts
        String pdfSha256,       // hex SHA-256 of the PDF bytes AT ISSUE; null when PDF skipped
        String mappingVersion,  // version of the module that produced this document; immutable post-create
        Instant createdAt,
        Instant updatedAt
    ) {}

    public record Filter(
        String mappingId,
        String client,
        String periode,
        String status,
        String query
    ) {}

    public record Totals(BigDecimal ht, BigDecimal tva, BigDecimal ttc, int count) {}

    private final String jdbcUrl;

    public DocumentStore(@Value("${docflow.data-dir:./data}") String dataDir) throws Exception {
        Path dir = Path.of(dataDir).toAbsolutePath();
        Files.createDirectories(dir);
        this.jdbcUrl = "jdbc:h2:file:" + dir.resolve("sequences") + ";AUTO_SERVER=TRUE";
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement s = c.createStatement()) {
            s.execute("""
                CREATE TABLE IF NOT EXISTS docflow_documents (
                    id                VARCHAR(36)  PRIMARY KEY,
                    mapping_id        VARCHAR(100) NOT NULL,
                    status            VARCHAR(20)  NOT NULL,
                    numero            VARCHAR(50),
                    prefix            VARCHAR(20),
                    yr                INT,
                    seq_number        INT,
                    client            VARCHAR(500),
                    periode           VARCHAR(100),
                    montant_ht        DECIMAL(19,4),
                    montant_tva       DECIMAL(19,4),
                    montant_ttc       DECIMAL(19,4),
                    references_id     VARCHAR(36),
                    references_numero VARCHAR(50),
                    inputs_json       CLOB,
                    source_a_b64      CLOB,
                    source_name       VARCHAR(255),
                    sources_json      CLOB,
                    docx_path         VARCHAR(500),
                    pdf_path          VARCHAR(500),
                    docx_sha256       VARCHAR(64),
                    pdf_sha256        VARCHAR(64),
                    mapping_version   VARCHAR(50),
                    created_at        TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    updated_at        TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
                """);
            // Idempotent additive migration — add columns one at a time so
            // installs created before each change get the new ones on next
            // boot. H2 throws on "column already exists" which we swallow.
            for (String ddl : new String[] {
                "ALTER TABLE docflow_documents ADD COLUMN sources_json    CLOB",
                "ALTER TABLE docflow_documents ADD COLUMN docx_sha256     VARCHAR(64)",
                "ALTER TABLE docflow_documents ADD COLUMN pdf_sha256      VARCHAR(64)",
                "ALTER TABLE docflow_documents ADD COLUMN mapping_version VARCHAR(50)"
            }) {
                try { s.execute(ddl); } catch (SQLException ignored) { /* already present */ }
            }
            s.execute("CREATE INDEX IF NOT EXISTS idx_docs_mapping_period "
                    + "ON docflow_documents(mapping_id, periode, status)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_docs_status "
                    + "ON docflow_documents(status)");
        }
        log.info("Document store at {}", jdbcUrl);
    }

    // ── create / update ────────────────────────────────────────────────

    public Document insert(Document d) {
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO docflow_documents (id, mapping_id, status, numero, prefix, yr, "
               + "seq_number, client, periode, montant_ht, montant_tva, montant_ttc, "
               + "references_id, references_numero, inputs_json, source_a_b64, source_name, "
               + "sources_json, docx_path, pdf_path, docx_sha256, pdf_sha256, mapping_version) "
               + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, d.id());
            ps.setString(2, d.mappingId());
            ps.setString(3, d.status().name());
            setNullable(ps, 4, d.numero());
            setNullable(ps, 5, d.prefix());
            setIntOrNull(ps, 6, d.year());
            setIntOrNull(ps, 7, d.seqNumber());
            ps.setString(8, nullToEmpty(d.client()));
            ps.setString(9, nullToEmpty(d.periode()));
            setBdOrNull(ps, 10, d.montantHt());
            setBdOrNull(ps, 11, d.montantTva());
            setBdOrNull(ps, 12, d.montantTtc());
            setNullable(ps, 13, d.referencesId());
            setNullable(ps, 14, d.referencesNumero());
            ps.setString(15, d.inputsJson());
            ps.setString(16, d.sourceAB64());
            ps.setString(17, d.sourceName());
            setNullable(ps, 18, d.sourcesJson());
            ps.setString(19, d.docxPath());
            ps.setString(20, d.pdfPath());
            setNullable(ps, 21, d.docxSha256());
            setNullable(ps, 22, d.pdfSha256());
            setNullable(ps, 23, d.mappingVersion());
            ps.executeUpdate();
            return findById(d.id()).orElseThrow();
        } catch (SQLException e) {
            throw new RuntimeException("insert document failed", e);
        }
    }

    /** Switch a draft to EMISE, stamping its numero + seq_number + the
     *  SHA-256 of the final DOCX and PDF bytes. Caller must hold the
     *  sequence transaction (see
     *  {@code H2SequenceStore.allocateAtomically}). The hashes are what
     *  {@code /api/v1/integrity} compares against the files on disk later. */
    public void markIssued(Connection c, String id, String numero, String prefix,
                           int year, int seqNumber, String docxPath, String pdfPath,
                           String docxSha256, String pdfSha256) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
            "UPDATE docflow_documents SET status='EMISE', numero=?, prefix=?, yr=?, seq_number=?, "
          + "docx_path=?, pdf_path=?, docx_sha256=?, pdf_sha256=?, "
          + "updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='BROUILLON'")) {
            ps.setString(1, numero);
            ps.setString(2, prefix);
            ps.setInt   (3, year);
            ps.setInt   (4, seqNumber);
            ps.setString(5, docxPath);
            ps.setString(6, pdfPath);
            setNullable(ps, 7, docxSha256);
            setNullable(ps, 8, pdfSha256);
            ps.setString(9, id);
            if (ps.executeUpdate() != 1) throw new SQLException("markIssued: no BROUILLON row found for " + id);
        }
    }

    public void markCancelled(String id) {
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE docflow_documents SET status='ANNULEE', updated_at=CURRENT_TIMESTAMP "
               + "WHERE id=? AND status='EMISE'")) {
            ps.setString(1, id);
            if (ps.executeUpdate() != 1) throw new RuntimeException("markCancelled: no EMISE row for " + id);
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public boolean deleteDraft(String id) {
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             PreparedStatement ps = c.prepareStatement(
                 "DELETE FROM docflow_documents WHERE id=? AND status='BROUILLON'")) {
            ps.setString(1, id);
            return ps.executeUpdate() == 1;
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    // ── read ───────────────────────────────────────────────────────────

    public Optional<Document> findById(String id) {
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             PreparedStatement ps = c.prepareStatement(
                 "SELECT * FROM docflow_documents WHERE id=?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    /** Is there an EMISE sibling with same (mapping, client, periode)? */
    public Optional<Document> findEmiseForPeriod(String mappingId, String client, String periode) {
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             PreparedStatement ps = c.prepareStatement(
                 "SELECT * FROM docflow_documents WHERE mapping_id=? AND client=? AND periode=? "
               + "AND status='EMISE' ORDER BY created_at DESC LIMIT 1")) {
            ps.setString(1, mappingId);
            ps.setString(2, nullToEmpty(client));
            ps.setString(3, nullToEmpty(periode));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public List<Document> search(Filter f) {
        StringBuilder sql = new StringBuilder(
            "SELECT * FROM docflow_documents WHERE 1=1 ");
        List<Object> args = new ArrayList<>();
        if (!blank(f.mappingId())) { sql.append("AND mapping_id=? ");  args.add(f.mappingId()); }
        if (!blank(f.client()))    { sql.append("AND LOWER(client) LIKE ? "); args.add("%" + f.client().toLowerCase() + "%"); }
        if (!blank(f.periode()))   { sql.append("AND LOWER(periode) LIKE ? "); args.add("%" + f.periode().toLowerCase() + "%"); }
        if (!blank(f.status()))    { sql.append("AND status=? ");      args.add(f.status()); }
        if (!blank(f.query())) {
            sql.append("AND (LOWER(numero) LIKE ? OR LOWER(client) LIKE ? OR LOWER(periode) LIKE ?) ");
            String q = "%" + f.query().toLowerCase() + "%";
            args.add(q); args.add(q); args.add(q);
        }
        sql.append("ORDER BY created_at DESC");
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             PreparedStatement ps = c.prepareStatement(sql.toString())) {
            for (int i = 0; i < args.size(); i++) ps.setObject(i + 1, args.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                List<Document> out = new ArrayList<>();
                while (rs.next()) out.add(map(rs));
                return out;
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    /** Server-computed totals so the CSV export and the UI list match to the penny.
     *
     *  <p>v2 semantics: include EVERY issued document (EMISE and ANNULEE
     *  invoices + their avoirs). Because an avoir carries the amounts
     *  negated, {@code invoice + avoir = 0} and the TOTAL row nets to zero —
     *  which is the accountant-correct view of "money actually billed". The
     *  previous behaviour (skip ANNULEE) under-counted because the avoir was
     *  still contributing. Drafts stay excluded since no number was consumed
     *  for them yet.</p> */
    public Totals totalsOf(List<Document> docs) {
        BigDecimal h = BigDecimal.ZERO, v = BigDecimal.ZERO, t = BigDecimal.ZERO;
        for (Document d : docs) {
            if (d.status() == Status.BROUILLON) continue; // drafts never contribute
            if (d.montantHt()  != null) h = h.add(d.montantHt());
            if (d.montantTva() != null) v = v.add(d.montantTva());
            if (d.montantTtc() != null) t = t.add(d.montantTtc());
        }
        return new Totals(h, v, t, docs.size());
    }

    // ── row mapper ─────────────────────────────────────────────────────

    private static Document map(ResultSet rs) throws SQLException {
        return new Document(
            rs.getString("id"),
            rs.getString("mapping_id"),
            Status.valueOf(rs.getString("status")),
            rs.getString("numero"),
            rs.getString("prefix"),
            getIntOrNull(rs, "yr"),
            getIntOrNull(rs, "seq_number"),
            rs.getString("client"),
            rs.getString("periode"),
            rs.getBigDecimal("montant_ht"),
            rs.getBigDecimal("montant_tva"),
            rs.getBigDecimal("montant_ttc"),
            rs.getString("references_id"),
            rs.getString("references_numero"),
            rs.getString("inputs_json"),
            rs.getString("source_a_b64"),
            rs.getString("source_name"),
            rs.getString("sources_json"),
            rs.getString("docx_path"),
            rs.getString("pdf_path"),
            rs.getString("docx_sha256"),
            rs.getString("pdf_sha256"),
            rs.getString("mapping_version"),
            ts(rs, "created_at"),
            ts(rs, "updated_at")
        );
    }

    private static Instant ts(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static Integer getIntOrNull(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static void setNullable(PreparedStatement ps, int i, String v) throws SQLException {
        if (v == null) ps.setNull(i, Types.VARCHAR); else ps.setString(i, v);
    }

    private static void setIntOrNull(PreparedStatement ps, int i, Integer v) throws SQLException {
        if (v == null) ps.setNull(i, Types.INTEGER); else ps.setInt(i, v);
    }

    private static void setBdOrNull(PreparedStatement ps, int i, BigDecimal v) throws SQLException {
        if (v == null) ps.setNull(i, Types.DECIMAL); else ps.setBigDecimal(i, v);
    }

    private static String nullToEmpty(String s) { return s == null ? "" : s; }
    private static boolean blank(String s) { return s == null || s.isBlank(); }

    public String jdbcUrl() { return jdbcUrl; }
}
