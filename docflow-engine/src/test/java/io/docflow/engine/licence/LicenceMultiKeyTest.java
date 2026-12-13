package io.docflow.engine.licence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Key-rotation story: a licence signed under keypair A must still verify
 * once the operator has rotated to keypair B, as long as {@code A.pub}
 * stays in the engine's trust directory. Any key file in the directory
 * (filename unimportant, extension {@code .pub}) is tried in turn.
 */
class LicenceMultiKeyTest {

    @Test
    void verifies_licenceSignedUnderAnyKeyInTheTrustDir(@TempDir Path tmp) throws Exception {
        Path dataDir = tmp.resolve("data");    Files.createDirectories(dataDir);
        Path keysDir = tmp.resolve("keys");    Files.createDirectories(keysDir);

        KeyPair rotatedOut = TestLicences.newKeyPair();   // old key (that signed the licence)
        KeyPair current    = TestLicences.newKeyPair();   // new key (future issues)
        TestLicences.writePublicKey(rotatedOut.getPublic(), keysDir.resolve("op.pub"));
        TestLicences.writePublicKey(current.getPublic(),    keysDir.resolve("op2.pub"));

        Path licence = dataDir.resolve("licence.json");
        TestLicences.writeSignedLicence(licence, rotatedOut,
            "Old Key Co", LocalDate.now().plusYears(1), List.of("*"), null);

        DevKeyOverrides overrides = new DevKeyOverrides("", keysDir.toString(), "");
        LicenceService svc = new LicenceService(
            dataDir.toString(), licence.toString(),
            /* audit-log only, no effect on key loading: */ "",
            /* audit-log only, no effect on key loading: */ keysDir.toString(),
            overrides);

        assertThat(svc.state().status())
            .as("licence signed under rotated-out key must still verify via keys-dir")
            .isEqualTo(LicenceStatus.OK);
    }

    @Test
    void rejects_whenNoKeyInTrustDirMatches(@TempDir Path tmp) throws Exception {
        Path dataDir = tmp.resolve("data");    Files.createDirectories(dataDir);
        Path keysDir = tmp.resolve("keys");    Files.createDirectories(keysDir);

        KeyPair signer   = TestLicences.newKeyPair();
        KeyPair stranger = TestLicences.newKeyPair();
        TestLicences.writePublicKey(stranger.getPublic(), keysDir.resolve("stranger.pub"));

        Path licence = dataDir.resolve("licence.json");
        TestLicences.writeSignedLicence(licence, signer,
            "Mystery Co", LocalDate.now().plusYears(1), List.of("*"), null);

        DevKeyOverrides overrides = new DevKeyOverrides("", keysDir.toString(), "");
        LicenceService svc = new LicenceService(
            dataDir.toString(), licence.toString(), "", keysDir.toString(), overrides);

        assertThat(svc.state().status()).isEqualTo(LicenceStatus.INVALID_SIGNATURE);
    }
}
