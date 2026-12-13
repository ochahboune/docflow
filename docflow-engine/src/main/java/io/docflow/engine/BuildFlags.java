package io.docflow.engine;

/**
 * Backward-compatible alias for {@link BuildInfo}. New code should reference
 * {@link BuildInfo} directly; this class exists so the engine's many
 * {@code BuildFlags.RELEASE_BUILD} call sites keep compiling after the
 * trusted-keys hardening rename.
 */
public final class BuildFlags {

    public static final boolean RELEASE_BUILD   = BuildInfo.RELEASE_BUILD;
    public static final String  BUILD_VERSION   = BuildInfo.BUILD_VERSION;
    public static final String  BUILD_TIMESTAMP = BuildInfo.BUILD_TIMESTAMP;
    public static final String  BUILD_COMMIT    = BuildInfo.BUILD_COMMIT;

    private BuildFlags() {}
}
