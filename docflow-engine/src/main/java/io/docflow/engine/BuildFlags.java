package io.docflow.engine;

import java.util.Properties;

/**
 * Build-time flags read from {@code META-INF/docflow-build.properties}, which
 * Maven's resource filter populates from the active profile's properties.
 *
 * <p><strong>These are not runtime overridable.</strong> A client cannot flip
 * {@link #RELEASE_BUILD} via {@code -Ddocflow.release.build=false}, env var
 * or CLI arg: the file is baked into the jar at build time. In particular,
 * release jars (built with {@code -Pobfuscate}) have {@code release=true},
 * which disables the licence and module public-key override properties so a
 * client-side flag cannot graft a foreign trust anchor into the engine.</p>
 *
 * <p>Fail-closed: a missing or unreadable properties file is treated as a
 * release build. An attacker who strips the file can only make the engine
 * more suspicious, not less.</p>
 */
public final class BuildFlags {

    /** {@code true} in release (obfuscated) builds; {@code false} in dev builds. */
    public static final boolean RELEASE_BUILD;

    /** Build version pulled from {@code ${project.version}}, e.g. {@code 1.0.0}. */
    public static final String BUILD_VERSION;

    /** ISO-8601 timestamp of when the jar was packaged. */
    public static final String BUILD_TIMESTAMP;

    static {
        boolean release = true;                 // fail-closed default
        String version = "unknown";
        String ts = "unknown";
        try (var in = BuildFlags.class.getResourceAsStream("/META-INF/docflow-build.properties")) {
            if (in != null) {
                Properties p = new Properties();
                p.load(in);
                release = "true".equalsIgnoreCase(p.getProperty("release", "true"));
                version = p.getProperty("build.version", "unknown");
                ts      = p.getProperty("build.timestamp", "unknown");
            }
        } catch (Exception ignored) {
            // Keep fail-closed defaults.
        }
        RELEASE_BUILD   = release;
        BUILD_VERSION   = version;
        BUILD_TIMESTAMP = ts;
    }

    private BuildFlags() {}
}
