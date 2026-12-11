package io.docflow.engine.licence;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** JDK-native Ed25519 signature verification. No BouncyCastle, no network.
 *  The private-key side lives exclusively in {@code docflow-licence-cli}. */
public final class Ed25519 {

    private Ed25519() {}

    /** Load an Ed25519 public key from a PEM-ish base64 blob (X.509 SPKI). */
    public static PublicKey loadPublicKey(byte[] der) throws Exception {
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der));
    }

    /** Load a base64-encoded X.509 SPKI key from a classpath resource
     *  (e.g. {@code /docflow.pub}). */
    public static PublicKey loadPublicKeyFromClasspath(String resource) throws Exception {
        try (var in = Ed25519.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException(
                "Public key resource not found: " + resource);
            String pem = new String(in.readAllBytes()).trim();
            // Accept either raw base64 or full PEM blocks.
            String b64 = pem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----",   "")
                .replaceAll("\\s+", "");
            return loadPublicKey(Base64.getDecoder().decode(b64));
        }
    }

    public static PublicKey loadPublicKeyFromFile(Path p) throws Exception {
        return loadPublicKeyFromStream(Files.newInputStream(p));
    }

    /** Load a base64-encoded X.509 SPKI key from any input stream (used to
     *  iterate a packaged {@code /trusted-keys/} directory via Spring's
     *  resource resolver). Closes the stream. */
    public static PublicKey loadPublicKeyFromStream(java.io.InputStream in) throws Exception {
        try (in) {
            String pem = new String(in.readAllBytes()).trim();
            String b64 = pem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----",   "")
                .replaceAll("\\s+", "");
            return loadPublicKey(Base64.getDecoder().decode(b64));
        }
    }

    public static boolean verify(PublicKey pub, byte[] message, byte[] signature) {
        try {
            Signature sig = Signature.getInstance("Ed25519");
            sig.initVerify(pub);
            sig.update(message);
            return sig.verify(signature);
        } catch (Exception e) {
            return false;
        }
    }
}
