package io.docflow.licence.cli;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Smoke: the CLI's {@code init} + {@code issue} round-trip. Verifies the
 * signature against the pub key emitted by {@code init} — if the canonical
 * JSON key order or field set ever drifts, the signature won't verify and
 * this test fails loudly.
 */
class CliRoundTripTest {

    @Test
    void init_then_issue_produces_aVerifiableLicence(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        // init
        withStdin("secretpassphrase\nsecretpassphrase\n", () ->
            Cli.main(new String[] { "init",
                "--key", tmp.toString(),
                "--name", "rt"
            })
        );
        Path priv = tmp.resolve("rt.priv.pem");
        Path pub  = tmp.resolve("rt.pub");
        assertThat(priv).exists();
        assertThat(pub).exists();

        // issue
        Path licenceFile = tmp.resolve("rt.licence.json");
        withStdin("secretpassphrase\n", () ->
            Cli.main(new String[] { "issue",
                "--key",    priv.toString(),
                "--client", "Round-Trip Co",
                "--until",  "2030-01-01",
                "--allow",  "cra-facture",
                "--out",    licenceFile.toString()
            })
        );
        assertThat(licenceFile).exists();
        String json = Files.readString(licenceFile);
        assertThat(json).contains("Round-Trip Co", "cra-facture", "signature");

        // Verify with the public key we just generated.
        java.security.PublicKey pubKey = loadPub(pub);
        var parsed = parse(json);
        byte[] canonical = canonicalise(parsed.lic());
        java.security.Signature v = java.security.Signature.getInstance("Ed25519");
        v.initVerify(pubKey);
        v.update(canonical);
        assertThat(v.verify(java.util.Base64.getDecoder().decode(parsed.sig())))
            .as("CLI's canonical JSON must match whatever the verifier uses")
            .isTrue();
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
            // Reset the Cli's internal stdin reader between tests.
            var f = Cli.class.getDeclaredField("stdinReader"); f.setAccessible(true);
            f.set(null, null);
            r.run();
        } finally {
            System.setIn(oldIn); System.setOut(oldOut); System.setErr(oldErr);
        }
    }

    static java.security.PublicKey loadPub(Path pem) throws Exception {
        String s = Files.readString(pem)
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replaceAll("\\s+", "");
        return java.security.KeyFactory.getInstance("Ed25519").generatePublic(
            new java.security.spec.X509EncodedKeySpec(java.util.Base64.getDecoder().decode(s)));
    }

    record Parsed(java.util.Map<String, Object> lic, String sig) {}

    static Parsed parse(String json) throws Exception {
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> m = new com.fasterxml.jackson.databind.ObjectMapper()
            .readValue(json, java.util.Map.class);
        String sig = (String) m.remove("signature");
        return new Parsed(m, sig);
    }

    static byte[] canonicalise(java.util.Map<String, Object> m) throws Exception {
        var om = com.fasterxml.jackson.databind.json.JsonMapper.builder()
            .enable(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .serializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
            .build();
        return om.writeValueAsBytes(new java.util.TreeMap<>(m));
    }
}
