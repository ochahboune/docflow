package io.docflow.licence.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code docflow-licence list --expiring 60d} must restrict to licences
 * whose {@code expiresAt} is within the given window AND print a French
 * reminder sentence the operator can forward verbatim to the client.
 */
class ListExpiringTest {

    @Test
    void list_expiring60d_prints_onlyEligibleRows_withFrenchReminder(@TempDir Path tmp) throws Exception {
        Path db   = tmp.resolve("registry.sqlite");
        Path keys = tmp.resolve("keys");

        withStdin("secretpassphrase\nsecretpassphrase\n", () ->
            Cli.main(new String[] { "init", "--key", keys.toString(), "--name", "op" }));
        Path priv = keys.resolve("op.priv.pem");

        String soon    = LocalDate.now().plusDays(30).toString();   // within 60d
        String far     = LocalDate.now().plusYears(2).toString();   // outside 60d
        String expired = LocalDate.now().minusDays(10).toString();  // past — excluded too

        withStdin("secretpassphrase\n", () ->
            Cli.main(new String[] { "issue",
                "--key", priv.toString(), "--db", db.toString(),
                "--client", "Acme Démo SARL", "--until", soon,
                "--allow", "cra-facture",
                "--out", tmp.resolve("l1.json").toString() }));
        withStdin("secretpassphrase\n", () ->
            Cli.main(new String[] { "issue",
                "--key", priv.toString(), "--db", db.toString(),
                "--client", "Zenith SA", "--until", far,
                "--allow", "cra-facture",
                "--out", tmp.resolve("l2.json").toString() }));
        withStdin("secretpassphrase\n", () ->
            Cli.main(new String[] { "issue",
                "--key", priv.toString(), "--db", db.toString(),
                "--client", "Oldco", "--until", expired,
                "--allow", "cra-facture",
                "--out", tmp.resolve("l3.json").toString() }));

        String out = capture(() -> Cli.main(new String[] {
            "list", "--db", db.toString(), "--expiring", "60d" }));
        assertThat(out)
            .as("Only the licence expiring within 60 days is listed")
            .contains("Acme Démo SARL")
            .doesNotContain("Zenith SA")
            .doesNotContain("Oldco");
        assertThat(out)
            .as("Reminder sentence addressed to the client and French-formatted date")
            .contains("Bonjour Acme Démo SARL", "arrive à échéance le",
                      LocalDate.now().plusDays(30)
                          .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")));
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
        try { System.setOut(new PrintStream(buf)); r.run(); }
        finally { System.setOut(oldOut); }
        return buf.toString();
    }
}
