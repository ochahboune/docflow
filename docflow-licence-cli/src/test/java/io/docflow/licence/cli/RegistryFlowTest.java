package io.docflow.licence.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers the SQLite-backed Aryamind registry: an {@code issue} persists the
 * envelope + audit row; {@code renew / add-mapping / remove-mapping} re-sign
 * and update the row; {@code list / show / export-csv / audit} read back.
 * {@code rotate-key} generates a second keypair and records the event.
 *
 * All subcommands are driven by {@link Cli#main}. If any signature produced
 * by the re-sign path drifts from what the engine accepts, {@link #verify}
 * will fail loudly.
 */
class RegistryFlowTest {

    @Test
    void registry_roundTrip_issue_renew_addRemove_listExportAudit_rotate(@TempDir Path tmp) throws Exception {
        Path registry = tmp.resolve("registry.sqlite");

        // ── init ───────────────────────────────────────────────────
        withStdin("secretpassphrase\nsecretpassphrase\n", () ->
            Cli.main(new String[] { "init", "--key", tmp.toString(), "--name", "op" })
        );
        Path priv = tmp.resolve("op.priv.pem");
        Path pub  = tmp.resolve("op.pub");

        // ── issue (persists to registry) ───────────────────────────
        Path licenceFile = tmp.resolve("l1.json");
        withStdin("secretpassphrase\n", () ->
            Cli.main(new String[] { "issue",
                "--key",    priv.toString(),
                "--db",     registry.toString(),
                "--client", "Acme Démo SARL",
                "--until",  "2027-06-30",
                "--allow",  "cra-facture",
                "--out",    licenceFile.toString() })
        );
        assertThat(registry).exists();
        assertThat(licenceFile).exists();
        verify(pub, Files.readString(licenceFile));

        // ── list ──────────────────────────────────────────────────
        String listOut = capture(() -> Cli.main(new String[] { "list", "--db", registry.toString() }));
        assertThat(listOut).contains("Acme Démo SARL", "cra-facture", "2027-06-30");

        // ── pull the UUID for follow-ups ───────────────────────────
        // list prints "<uuid>  <client>  <expires>  <mappings>" per row.
        String id = listOut.lines().filter(l -> l.contains("Acme Démo SARL")).findFirst().orElseThrow()
            .split("\\s+")[0];
        assertThat(id).matches("[0-9a-f-]{36}");

        // ── show ──────────────────────────────────────────────────
        String showOut = capture(() -> Cli.main(new String[] {
            "show", "--db", registry.toString(), "--id", id }));
        assertThat(showOut).contains("Acme Démo SARL", "cra-facture");

        // ── renew ─────────────────────────────────────────────────
        Path renewed = tmp.resolve("l1-renewed.json");
        withStdin("secretpassphrase\n", () ->
            Cli.main(new String[] { "renew",
                "--db",    registry.toString(),
                "--id",    id,
                "--until", "2028-06-30",
                "--key",   priv.toString(),
                "--out",   renewed.toString() })
        );
        assertThat(renewed).exists();
        String renewedJson = Files.readString(renewed);
        assertThat(renewedJson).contains("2028-06-30");
        verify(pub, renewedJson);

        // ── add-mapping ───────────────────────────────────────────
        Path added = tmp.resolve("l1-add.json");
        withStdin("secretpassphrase\n", () ->
            Cli.main(new String[] { "add-mapping",
                "--db",      registry.toString(),
                "--id",      id,
                "--mapping", "example-cra-facture",
                "--key",     priv.toString(),
                "--out",     added.toString() })
        );
        String addedJson = Files.readString(added);
        assertThat(addedJson).contains("cra-facture", "example-cra-facture");
        verify(pub, addedJson);

        // ── remove-mapping ────────────────────────────────────────
        Path removed = tmp.resolve("l1-remove.json");
        withStdin("secretpassphrase\n", () ->
            Cli.main(new String[] { "remove-mapping",
                "--db",      registry.toString(),
                "--id",      id,
                "--mapping", "cra-facture",
                "--key",     priv.toString(),
                "--out",     removed.toString() })
        );
        String removedJson = Files.readString(removed);
        assertThat(removedJson).doesNotContain("\"cra-facture\"");
        assertThat(removedJson).contains("example-cra-facture");
        verify(pub, removedJson);

        // ── export-csv ────────────────────────────────────────────
        Path csv = tmp.resolve("registry.csv");
        Cli.main(new String[] { "export-csv",
            "--db", registry.toString(), "--out", csv.toString() });
        String csvBody = Files.readString(csv);
        assertThat(csvBody.lines().findFirst().orElse(""))
            .as("CSV header").contains("id", "client", "expiresAt", "allowedMappings");
        assertThat(csvBody).contains("Acme Démo SARL");

        // ── audit ─────────────────────────────────────────────────
        String auditOut = capture(() -> Cli.main(new String[] {
            "audit", "--db", registry.toString() }));
        // ISSUE + RENEW + ADD_MAPPING + REMOVE_MAPPING at minimum.
        assertThat(auditOut).contains("ISSUE", "RENEW", "ADD_MAPPING", "REMOVE_MAPPING");

        // ── rotate-key ────────────────────────────────────────────
        withStdin("anothersecret!\nanothersecret!\n", () ->
            Cli.main(new String[] { "rotate-key",
                "--db",   registry.toString(),
                "--key",  tmp.toString(),
                "--name", "op2" })
        );
        assertThat(tmp.resolve("op2.priv.pem")).exists();
        assertThat(tmp.resolve("op2.pub")).exists();
        String auditAfterRotate = capture(() -> Cli.main(new String[] {
            "audit", "--db", registry.toString() }));
        assertThat(auditAfterRotate).contains("ROTATE_KEY", "op2");
    }

    // ── helpers ────────────────────────────────────────────────

    interface R { void run() throws Exception; }

    static void withStdin(String input, R r) throws Exception {
        InputStream oldIn = System.in;
        PrintStream oldOut = System.out, oldErr = System.err;
        try {
            System.setIn(new ByteArrayInputStream(input.getBytes()));
            System.setOut(new PrintStream(new ByteArrayOutputStream()));
            System.setErr(new PrintStream(new ByteArrayOutputStream()));
            var f = Cli.class.getDeclaredField("stdinReader"); f.setAccessible(true);
            f.set(null, null);
            r.run();
        } finally {
            System.setIn(oldIn); System.setOut(oldOut); System.setErr(oldErr);
        }
    }

    static String capture(R r) throws Exception {
        PrintStream oldOut = System.out;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(buf));
            r.run();
        } finally {
            System.setOut(oldOut);
        }
        return buf.toString();
    }

    static void verify(Path pubPem, String envelopeJson) throws Exception {
        String s = Files.readString(pubPem)
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replaceAll("\\s+", "");
        var pubKey = java.security.KeyFactory.getInstance("Ed25519")
            .generatePublic(new java.security.spec.X509EncodedKeySpec(Base64.getDecoder().decode(s)));
        @SuppressWarnings("unchecked")
        Map<String, Object> m = new com.fasterxml.jackson.databind.ObjectMapper()
            .readValue(envelopeJson, Map.class);
        String sig = (String) m.remove("signature");
        var om = com.fasterxml.jackson.databind.json.JsonMapper.builder()
            .enable(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .serializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
            .build();
        byte[] canonical = om.writeValueAsBytes(new java.util.TreeMap<>(m));
        var v = java.security.Signature.getInstance("Ed25519");
        v.initVerify(pubKey);
        v.update(canonical);
        assertThat(v.verify(Base64.getDecoder().decode(sig)))
            .as("re-signed envelope must verify against pub key").isTrue();
    }
}
