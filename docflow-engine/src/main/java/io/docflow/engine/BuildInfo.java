package io.docflow.engine;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Properties;

/**
 * Build-time constants read from {@code META-INF/docflow-build.properties},
 * which Maven's resource filter populates from the active profile. The
 * properties file is BAKED INTO THE JAR at build time; the engine never
 * reads system properties, env vars or CLI flags to populate these fields.
 *
 * <p>Gates that depend on these values therefore cannot be flipped at
 * runtime by a client — in particular {@link #RELEASE_BUILD}, which
 * controls whether the licence + module public-key override properties
 * are honoured (dev only) or ignored (release).</p>
 *
 * <p>Fail-closed: a missing or unreadable properties file is treated as a
 * release build. An attacker who strips the file can only make the engine
 * more suspicious, not less.</p>
 */
public final class BuildInfo {

    /** {@code true} in release (obfuscated) builds; {@code false} in dev builds. */
    public static final boolean RELEASE_BUILD;

    /** Build version pulled from {@code ${project.version}}, e.g. {@code 1.0.0}. */
    public static final String BUILD_VERSION;

    /** ISO-8601 timestamp of when the jar was packaged. */
    public static final String BUILD_TIMESTAMP;

    /** SHA-256 (hex, lowercase, no colons) of the CI TEST licence public key
     *  the release pipeline must never accidentally ship. When non-blank and
     *  this is a release build, the engine refuses to start if the embedded
     *  {@code /docflow.pub} matches. Blank in local/snapshot builds — the
     *  check is a no-op there. */
    public static final String TEST_PUB_FINGERPRINT;

    static {
        boolean release = true;                 // fail-closed default
        String version = "unknown";
        String ts = "unknown";
        String testFp = "";
        try (var in = BuildInfo.class.getResourceAsStream("/META-INF/docflow-build.properties")) {
            if (in != null) {
                Properties p = new Properties();
                p.load(in);
                release = "true".equalsIgnoreCase(p.getProperty("release", "true"));
                version = p.getProperty("build.version", "unknown");
                ts      = p.getProperty("build.timestamp", "unknown");
                testFp  = p.getProperty("test.pub.fingerprint", "").trim().toLowerCase();
            }
        } catch (Exception ignored) {
            // Keep fail-closed defaults.
        }
        RELEASE_BUILD        = release;
        BUILD_VERSION        = version;
        BUILD_TIMESTAMP      = ts;
        TEST_PUB_FINGERPRINT = testFp;
    }

    private BuildInfo() {}

    /** SHA-256 hex of the embedded {@code /docflow.pub} raw bytes (DER after
     *  PEM strip). Returns {@code null} when the resource is missing.
     *  Used by the startup self-check that refuses to run a release build
     *  with the CI test key embedded. */
    public static String embeddedLicencePubFingerprint() {
        return classpathPubFingerprint("/docflow.pub");
    }

    /** Same, for the module-signing key. */
    public static String embeddedModulePubFingerprint() {
        return classpathPubFingerprint("/docflow-module.pub");
    }

    private static String classpathPubFingerprint(String resource) {
        try (var in = BuildInfo.class.getResourceAsStream(resource)) {
            if (in == null) return null;
            String pem = new String(in.readAllBytes());
            String b64 = pem.replaceAll("-----BEGIN [^-]+-----", "")
                            .replaceAll("-----END [^-]+-----", "")
                            .replaceAll("\\s+", "");
            byte[] der = Base64.getDecoder().decode(b64);
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(der);
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (IOException | java.security.NoSuchAlgorithmException | IllegalArgumentException e) {
            return null;
        }
    }
}
