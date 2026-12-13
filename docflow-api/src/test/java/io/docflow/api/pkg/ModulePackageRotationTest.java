package io.docflow.api.pkg;

import org.junit.jupiter.api.Test;

import java.security.*;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * {@link ModulePackage#verify(ModulePackage.Parsed, Iterable)} must accept a
 * rotation set: the first key that verifies wins; rejection only when
 * none match.
 */
class ModulePackageRotationTest {

    @Test
    void verify_succeeds_whenOneKeyInRotationSetMatches() throws Exception {
        KeyPair rotatedOut = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPair current    = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();

        byte[] dfmod = ModulePackage.pack(
            new ModuleManifest("cra", "1.0.0", "1.0.0", null, null, "notes"),
            new byte[] { 1, 2, 3 },
            m -> {
                Signature s = Signature.getInstance("Ed25519");
                s.initSign(rotatedOut.getPrivate());
                s.update(m);
                return s.sign();
            });
        ModulePackage.Parsed parsed;
        try (var in = new java.io.ByteArrayInputStream(dfmod)) {
            java.nio.file.Path tmp = java.nio.file.Files.createTempFile("rot-", ".dfmod");
            java.nio.file.Files.write(tmp, dfmod);
            parsed = ModulePackage.read(tmp);
            java.nio.file.Files.delete(tmp);
        }

        // Current key first, rotated-out second — succeeds because the
        // rotated-out key is the one that signed this .dfmod.
        assertThatCode(() ->
            ModulePackage.verify(parsed, List.of(current.getPublic(), rotatedOut.getPublic())))
            .as("rotation set must accept a .dfmod signed under any listed key")
            .doesNotThrowAnyException();
    }

    @Test
    void verify_fails_whenNoKeyInRotationSetMatches() throws Exception {
        KeyPair signer    = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPair stranger1 = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPair stranger2 = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();

        byte[] dfmod = ModulePackage.pack(
            new ModuleManifest("cra", "1.0.0", "1.0.0", null, null, "notes"),
            new byte[] { 1, 2, 3 },
            m -> {
                Signature s = Signature.getInstance("Ed25519");
                s.initSign(signer.getPrivate());
                s.update(m);
                return s.sign();
            });
        java.nio.file.Path tmp = java.nio.file.Files.createTempFile("rot-", ".dfmod");
        java.nio.file.Files.write(tmp, dfmod);
        ModulePackage.Parsed parsed = ModulePackage.read(tmp);
        java.nio.file.Files.delete(tmp);

        assertThatThrownBy(() ->
            ModulePackage.verify(parsed, List.of(stranger1.getPublic(), stranger2.getPublic())))
            .as("none of the rotation-set keys verifies → French rejection message")
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Signature .dfmod invalide");
    }
}
