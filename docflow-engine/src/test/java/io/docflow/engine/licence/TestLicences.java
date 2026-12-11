package io.docflow.engine.licence;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;

/**
 * Integration-test helper. Generates an ephemeral Ed25519 keypair, writes
 * the public key to a temp PEM file (so the engine can load it via
 * {@code docflow.licence.public-key-file}), and signs licence JSON that
 * the engine then accepts.
 */
public final class TestLicences {

    private TestLicences() {}

    public static KeyPair newKeyPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    public static void writePublicKey(PublicKey pub, Path file) throws Exception {
        String b64 = Base64.getEncoder().encodeToString(pub.getEncoded());
        Files.writeString(file,
            "-----BEGIN PUBLIC KEY-----\n" + b64 + "\n-----END PUBLIC KEY-----\n");
    }

    public static void writeSignedLicence(Path file, KeyPair kp,
                                          String client,
                                          LocalDate expiresAt,
                                          List<String> allowedMappings,
                                          String machineFingerprint) throws Exception {
        Licence lic = new Licence(
            client, LocalDate.now().minusDays(1), expiresAt,
            allowedMappings, machineFingerprint);
        byte[] bytes = LicenceJson.canonicalBytes(lic);
        Signature sig = Signature.getInstance("Ed25519");
        sig.initSign(kp.getPrivate());
        sig.update(bytes);
        String signatureB64 = Base64.getEncoder().encodeToString(sig.sign());
        Files.writeString(file, LicenceJson.writeEnvelope(lic, signatureB64));
    }
}
