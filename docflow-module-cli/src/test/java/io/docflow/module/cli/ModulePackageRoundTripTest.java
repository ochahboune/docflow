package io.docflow.module.cli;

import io.docflow.api.pkg.ModuleManifest;
import io.docflow.api.pkg.ModulePackage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.security.*;

import static org.assertj.core.api.Assertions.*;

/** The pack → verify round-trip and the three negative cases (tampered jar,
 *  tampered manifest, foreign key) that the UI's /modules/install must reject
 *  before touching the engine's mappings dir. */
class ModulePackageRoundTripTest {

    @Test
    void roundTrip_packThenVerify_isGreen(@TempDir Path tmp) throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] jar = "fake-jar-bytes".getBytes();
        byte[] dfmod = ModulePackage.pack(
            new ModuleManifest("example-cra-facture", "1.2.0",
                "1.0.0", null, null,
                "## 1.2.0\n- nouveau champ TVA"),
            jar, msg -> sign(kp, msg));

        Path f = tmp.resolve("example-1.2.0.dfmod");
        Files.write(f, dfmod);
        ModulePackage.Parsed p = ModulePackage.read(f);
        assertThat(p.manifest().id()).isEqualTo("example-cra-facture");
        assertThat(p.manifest().version()).isEqualTo("1.2.0");
        assertThat(p.manifest().jarSha256())
            .as("packer must have computed the jar hash and stuffed it into the manifest")
            .isEqualTo(ModulePackage.sha256(jar));
        ModulePackage.verify(p, kp.getPublic()); // no throw = success
    }

    @Test
    void verify_fails_whenJarReplaced(@TempDir Path tmp) throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] dfmod = ModulePackage.pack(
            new ModuleManifest("m", "1.0.0", "1.0.0", null, null, "notes"),
            "jar-a".getBytes(), msg -> sign(kp, msg));
        // Unpack, swap the jar, repack with the ORIGINAL signature — the sha
        // check should catch it before the signature check is even relevant.
        Path f = tmp.resolve("m.dfmod");
        Files.write(f, dfmod);
        byte[] tampered = replaceEntry(dfmod, "module.jar", "jar-b-attacker".getBytes());
        Path f2 = tmp.resolve("m-swapped.dfmod");
        Files.write(f2, tampered);
        assertThatThrownBy(() -> ModulePackage.verify(ModulePackage.read(f2), kp.getPublic()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("le jar a été modifié");
    }

    @Test
    void verify_fails_whenManifestFieldEdited(@TempDir Path tmp) throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] dfmod = ModulePackage.pack(
            new ModuleManifest("m", "1.0.0", "1.0.0", null, null, "notes"),
            "jar".getBytes(), msg -> sign(kp, msg));
        // Rewrite the manifest to bump the version (keep everything else).
        byte[] originalManifest = extractEntry(dfmod, "manifest.json");
        String s = new String(originalManifest);
        String tamperedStr = s.replace("\"1.0.0\"", "\"9.9.9\"");
        byte[] tampered = replaceEntry(dfmod, "manifest.json",
            tamperedStr.getBytes());
        Path f = tmp.resolve("m-manifest-edit.dfmod");
        Files.write(f, tampered);
        assertThatThrownBy(() -> ModulePackage.verify(ModulePackage.read(f), kp.getPublic()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("clé publique inconnue ou manifest modifié");
    }

    @Test
    void verify_fails_whenSignedByForeignKey(@TempDir Path tmp) throws Exception {
        KeyPair signer   = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPair verifier = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] dfmod = ModulePackage.pack(
            new ModuleManifest("m", "1.0.0", "1.0.0", null, null, "notes"),
            "jar".getBytes(), msg -> sign(signer, msg));
        Path f = tmp.resolve("m-foreign.dfmod");
        Files.write(f, dfmod);
        assertThatThrownBy(() -> ModulePackage.verify(ModulePackage.read(f), verifier.getPublic()))
            .isInstanceOf(IllegalArgumentException.class);
    }

    // ── helpers ───────────────────────────────────────────────────

    private static byte[] sign(KeyPair kp, byte[] message) throws Exception {
        Signature sig = Signature.getInstance("Ed25519");
        sig.initSign(kp.getPrivate());
        sig.update(message);
        return sig.sign();
    }

    private static byte[] replaceEntry(byte[] zipBytes, String name, byte[] newContent) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (var in  = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zipBytes));
             var zos = new java.util.zip.ZipOutputStream(out)) {
            java.util.zip.ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                zos.putNextEntry(new java.util.zip.ZipEntry(e.getName()));
                if (e.getName().equals(name)) {
                    zos.write(newContent);
                } else {
                    in.transferTo(zos);
                }
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static byte[] extractEntry(byte[] zipBytes, String name) throws Exception {
        try (var in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zipBytes))) {
            java.util.zip.ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (e.getName().equals(name)) {
                    java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                    in.transferTo(b);
                    return b.toByteArray();
                }
            }
        }
        throw new AssertionError("no entry: " + name);
    }
}
