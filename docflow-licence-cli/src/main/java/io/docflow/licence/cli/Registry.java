package io.docflow.licence.cli;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * SQLite-backed registry of every licence Aryamind has issued. Two tables:
 * {@code licence} holds the signed envelope (plus denormalised columns used
 * by {@code list} and {@code export-csv}); {@code audit} appends one row per
 * state-changing command (issue / renew / add-mapping / remove-mapping /
 * rotate-key). The registry never signs anything — callers hand it a
 * pre-signed envelope. */
public final class Registry implements AutoCloseable {

    /** Schema version written to {@code meta} so future migrations can detect
     *  older files and refuse to open them silently. Bump on any DDL change. */
    static final int SCHEMA_VERSION = 1;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Connection c;

    public Registry(Path file) {
        try {
            // SQLite URL — no password. Journal mode WAL for better concurrent-read.
            this.c = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA journal_mode=WAL");
                s.execute("PRAGMA foreign_keys=ON");
                s.execute("""
                    CREATE TABLE IF NOT EXISTS meta (
                        k TEXT PRIMARY KEY,
                        v TEXT NOT NULL
                    )""");
                s.execute("""
                    CREATE TABLE IF NOT EXISTS licence (
                        id                   TEXT PRIMARY KEY,
                        client               TEXT NOT NULL,
                        issued_at            TEXT NOT NULL,
                        expires_at           TEXT NOT NULL,
                        allowed_mappings     TEXT NOT NULL,
                        machine_fingerprint  TEXT,
                        signature            TEXT NOT NULL,
                        envelope_json        TEXT NOT NULL,
                        created_at           TEXT NOT NULL,
                        updated_at           TEXT NOT NULL
                    )""");
                s.execute("""
                    CREATE TABLE IF NOT EXISTS audit (
                        id         INTEGER PRIMARY KEY AUTOINCREMENT,
                        ts         TEXT NOT NULL,
                        actor      TEXT NOT NULL,
                        action     TEXT NOT NULL,
                        licence_id TEXT,
                        details    TEXT
                    )""");
                s.execute("INSERT OR IGNORE INTO meta(k,v) VALUES('schema_version','"
                    + SCHEMA_VERSION + "')");
            }
        } catch (SQLException e) {
            throw new RuntimeException("open registry: " + e.getMessage(), e);
        }
    }

    @Override public void close() {
        try { c.close(); } catch (SQLException ignored) {}
    }

    // ── writes ────────────────────────────────────────────────────

    /** Insert a freshly signed envelope and log an ISSUE audit row. Returns
     *  the generated UUID (the registry's primary key, independent of the
     *  envelope's content — envelopes have no id of their own). */
    public String insertIssued(SignedLicence lic, String actor) {
        String id = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO licence(id, client, issued_at, expires_at,
                    allowed_mappings, machine_fingerprint, signature,
                    envelope_json, created_at, updated_at)
                VALUES(?,?,?,?,?,?,?,?,?,?)""")) {
            ps.setString(1, id);
            ps.setString(2, lic.client());
            ps.setString(3, lic.issuedAt());
            ps.setString(4, lic.expiresAt());
            ps.setString(5, JSON.writeValueAsString(lic.allowedMappings()));
            ps.setString(6, lic.machineFingerprint());
            ps.setString(7, lic.signature());
            ps.setString(8, lic.envelopeJson());
            ps.setString(9, now);
            ps.setString(10, now);
            ps.executeUpdate();
        } catch (Exception e) {
            throw new RuntimeException("insert licence: " + e.getMessage(), e);
        }
        appendAudit(actor, "ISSUE", id,
            "client=" + lic.client() + ";expires=" + lic.expiresAt()
          + ";mappings=" + lic.allowedMappings());
        return id;
    }

    /** Replace an existing row with a new signed envelope, bump {@code updated_at},
     *  and append an audit row with the given action + details. */
    public void updateLicence(String id, SignedLicence lic, String action,
                              String actor, String details) {
        String now = Instant.now().toString();
        try (PreparedStatement ps = c.prepareStatement("""
                UPDATE licence SET client=?, issued_at=?, expires_at=?,
                    allowed_mappings=?, machine_fingerprint=?, signature=?,
                    envelope_json=?, updated_at=?
                WHERE id=?""")) {
            ps.setString(1, lic.client());
            ps.setString(2, lic.issuedAt());
            ps.setString(3, lic.expiresAt());
            ps.setString(4, JSON.writeValueAsString(lic.allowedMappings()));
            ps.setString(5, lic.machineFingerprint());
            ps.setString(6, lic.signature());
            ps.setString(7, lic.envelopeJson());
            ps.setString(8, now);
            ps.setString(9, id);
            int n = ps.executeUpdate();
            if (n == 0) throw new RuntimeException("Unknown licence id: " + id);
        } catch (Exception e) {
            throw new RuntimeException("update licence: " + e.getMessage(), e);
        }
        appendAudit(actor, action, id, details);
    }

    /** Append an audit row. Called for any non-mutating event that still
     *  deserves an audit trail (e.g. ROTATE_KEY, which creates key files
     *  but doesn't touch the licence table). */
    public void appendAudit(String actor, String action, String licenceId, String details) {
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO audit(ts, actor, action, licence_id, details)
                VALUES(?,?,?,?,?)""")) {
            ps.setString(1, Instant.now().toString());
            ps.setString(2, actor);
            ps.setString(3, action);
            ps.setString(4, licenceId);
            ps.setString(5, details);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("audit insert: " + e.getMessage(), e);
        }
    }

    // ── reads ─────────────────────────────────────────────────────

    public List<Row> list() {
        List<Row> out = new ArrayList<>();
        try (Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("""
                 SELECT id, client, issued_at, expires_at, allowed_mappings,
                        machine_fingerprint, signature, envelope_json,
                        created_at, updated_at
                 FROM licence
                 ORDER BY created_at ASC""")) {
            while (rs.next()) out.add(readRow(rs));
        } catch (SQLException e) {
            throw new RuntimeException("list: " + e.getMessage(), e);
        }
        return out;
    }

    public Row get(String id) {
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT id, client, issued_at, expires_at, allowed_mappings,
                       machine_fingerprint, signature, envelope_json,
                       created_at, updated_at
                FROM licence WHERE id=?""")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return readRow(rs);
            }
        } catch (SQLException e) {
            throw new RuntimeException("get: " + e.getMessage(), e);
        }
    }

    public List<AuditRow> audit(int limit) {
        List<AuditRow> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT id, ts, actor, action, licence_id, details
                FROM audit ORDER BY id DESC LIMIT ?""")) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new AuditRow(
                        rs.getLong("id"),
                        rs.getString("ts"),
                        rs.getString("actor"),
                        rs.getString("action"),
                        rs.getString("licence_id"),
                        rs.getString("details")));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("audit: " + e.getMessage(), e);
        }
        return out;
    }

    private Row readRow(ResultSet rs) throws SQLException {
        @SuppressWarnings("unchecked")
        List<String> mappings;
        try {
            mappings = JSON.readValue(rs.getString("allowed_mappings"), List.class);
        } catch (Exception e) { mappings = List.of(); }
        return new Row(
            rs.getString("id"),
            rs.getString("client"),
            rs.getString("issued_at"),
            rs.getString("expires_at"),
            mappings,
            rs.getString("machine_fingerprint"),
            rs.getString("signature"),
            rs.getString("envelope_json"),
            rs.getString("created_at"),
            rs.getString("updated_at"));
    }

    // ── records ───────────────────────────────────────────────────

    public record SignedLicence(
        String client,
        String issuedAt,
        String expiresAt,
        List<String> allowedMappings,
        String machineFingerprint,
        String signature,
        String envelopeJson) {}

    public record Row(
        String id,
        String client,
        String issuedAt,
        String expiresAt,
        List<String> allowedMappings,
        String machineFingerprint,
        String signature,
        String envelopeJson,
        String createdAt,
        String updatedAt) {}

    public record AuditRow(
        long id,
        String ts,
        String actor,
        String action,
        String licenceId,
        String details) {}
}
