package io.docflow.engine;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * Build-time constants. Every field is a Java {@code public static final}
 * populated by the Maven {@code templating-maven-plugin} from the active
 * profile's properties at the {@code generate-sources} phase — the
 * substituted {@code .java} file lands under
 * {@code target/generated-sources/java-templates/} and is compiled into
 * the final jar.
 *
 * <p>Design intent: the release-vs-dev flag is NOT a runtime-readable
 * resource. An attacker who edits an entry inside the jar — a
 * {@code properties} file, a resource, an env var or a JVM argument —
 * cannot flip {@link #RELEASE_BUILD}. The field is baked as a literal
 * {@code true}/{@code false} into the bytecode, so flipping it requires
 * patching the class file itself. Even that would not help: in release
 * builds the dev-only {@code DevKeyOverrides} impl of
 * {@link io.docflow.engine.licence.KeyOverrideProvider} is physically
 * absent from the jar (its source folder {@code src/dev/java/} is not in
 * the {@code -Pobfuscate} compile source roots), so no code path exists
 * to read the override properties.</p>
 *
 * <p>Source lives at
 * {@code docflow-engine/src/main/java-templates/io/docflow/engine/BuildInfo.java}.
 * Do NOT create a second copy under {@code src/main/java/} — it would
 * shadow the generated one and quietly drop the release flag.</p>
 */
public final class BuildInfo {

    /** {@code true} in release (obfuscated) builds; {@code false} otherwise. */
    public static final boolean RELEASE_BUILD = ${docflow.release.build};

    /** Build version pulled from {@code ${project.version}}. */
    public static final String BUILD_VERSION = "${project.version}";

    /** ISO-8601 timestamp of when the jar was packaged. */
    public static final String BUILD_TIMESTAMP = "${build.timestamp}";

    /** Short git commit (populated by git-commit-id-maven-plugin). Falls
     *  back to {@code "unknown"} on non-git checkouts (CI tarballs). */
    public static final String BUILD_COMMIT = "${git.commit.id.abbrev}";

    /** SHA-256 (hex, lowercase, no colons) of the CI TEST licence public
     *  key the release pipeline must never accidentally ship. When
     *  non-blank and {@link #RELEASE_BUILD} is {@code true}, the engine
     *  refuses to start if the embedded {@code /docflow.pub} matches —
     *  protection against shipping a test-signed binary to a customer.
     *  Blank in local / snapshot builds → check is a no-op. */
    public static final String TEST_PUB_FINGERPRINT = "${docflow.test.pub.fingerprint}";

    private BuildInfo() {}

    /** SHA-256 hex of the embedded {@code /docflow.pub} raw bytes (DER
     *  after PEM strip). Returns {@code null} when the resource is
     *  missing. Used by the startup self-check that refuses to run a
     *  release build with the CI test key embedded. */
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
