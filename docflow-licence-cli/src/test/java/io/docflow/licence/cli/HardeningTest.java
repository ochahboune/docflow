package io.docflow.licence.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/** Key-hygiene checks that the signing-key handling never writes
 *  decrypted key material anywhere on disk the operator wouldn't expect,
 *  and that {@code --pkcs11} fails with a clear message when the token
 *  isn't actually plugged in. */
class HardeningTest {

    interface R { void run() throws Exception; }

    static void withStdin(String input, R r) throws Exception {
        InputStream oldIn = System.in;
        try {
            System.setIn(new ByteArrayInputStream(input.getBytes()));
            var f = Cli.class.getDeclaredField("stdinReader");
            f.setAccessible(true);
            f.set(null, null);
            r.run();
        } finally {
            System.setIn(oldIn);
        }
    }

    @Test
    void issue_doesNotLeave_unencryptedKeyMaterial_inOperatorTempDir(@TempDir Path tmp) throws Exception {
        // Set up a fresh system temp root so we can scan it afterwards.
        Path jvmTmp = Files.createDirectory(tmp.resolve("jvmtmp"));
        String origTmp = System.getProperty("java.io.tmpdir");
        System.setProperty("java.io.tmpdir", jvmTmp.toString());
        try {
            Path keys = tmp.resolve("keys");
            withStdin("secretpassphrase\nsecretpassphrase\n", () ->
                Cli.main(new String[] { "init", "--key", keys.toString(), "--name", "hardening" }));
            Path priv = keys.resolve("hardening.priv.pem");
            assertThat(priv).exists();

            withStdin("secretpassphrase\n", () ->
                Cli.main(new String[] { "issue",
                    "--key", priv.toString(),
                    "--client", "Ark SARL",
                    "--until", java.time.LocalDate.now().plusYears(1).toString(),
                    "--allow", "cra-facture",
                    "--out", tmp.resolve("lic.json").toString() }));

            // Walk the JVM temp dir. We must NOT find a file that looks like
            // a decrypted Ed25519 PKCS#8 key — specifically the un-encrypted
            // PEM header, which only ever lives in RAM.
            try (var stream = Files.walk(jvmTmp)) {
                List<String> hits = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        try {
                            String body = Files.readString(p);
                            return body.contains("BEGIN PRIVATE KEY")
                                || body.contains("BEGIN ED25519 PRIVATE KEY");
                        } catch (Exception e) { return false; }
                    })
                    .map(Path::toString)
                    .toList();
                assertThat(hits)
                    .as("no decrypted private-key PEM must leak into the JVM temp dir")
                    .isEmpty();
            }
        } finally {
            System.setProperty("java.io.tmpdir", origTmp);
        }
    }

    @Test
    void pkcs11_fails_cleanly_whenModuleCannotBeOpened(@TempDir Path tmp) throws Exception {
        Path keys = tmp.resolve("keys");
        withStdin("secretpassphrase\nsecretpassphrase\n", () ->
            Cli.main(new String[] { "init", "--key", keys.toString(), "--name", "p11" }));

        // Call signLicence through `issue` with a bogus PKCS#11 module.
        // The CLI must fail with a French message that includes "PKCS#11"
        // and NOT silently fall back to the file key.
        assertThatThrownBy(() ->
            withStdin("1234\n", () ->
                Cli.main(new String[] { "issue",
                    "--pkcs11", "/nonexistent/no-such-pkcs11.so",
                    "--slot",   "0",
                    "--key-label", "docflow-sign",
                    "--client", "Ark SARL",
                    "--until", java.time.LocalDate.now().plusYears(1).toString(),
                    "--allow", "cra-facture",
                    "--out", tmp.resolve("lic.json").toString() })))
            .as("a missing PKCS#11 module must surface a clear French failure")
            .isInstanceOfAny(IllegalStateException.class, RuntimeException.class)
            .hasMessageContaining("PKCS#11");
    }
}
