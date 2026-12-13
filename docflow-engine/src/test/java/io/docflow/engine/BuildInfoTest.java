package io.docflow.engine;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Smoke checks on the compile-time constants baked into {@link BuildInfo}
 *  by the Maven templating-maven-plugin. A drift (e.g. nobody wired the
 *  template filter) surfaces here before a release. */
class BuildInfoTest {

    @Test
    void release_build_is_false_in_dev_builds() {
        // The test suite runs under the default profile (no -Pobfuscate).
        // If this flips to true, something has activated the obfuscate
        // profile during `mvn test` and would silently lock the licence
        // override needed by integration tests.
        assertThat(BuildInfo.RELEASE_BUILD)
            .as("default profile (dev) must leave RELEASE_BUILD=false")
            .isFalse();
    }

    @Test
    void build_version_matches_project_version_shape() {
        assertThat(BuildInfo.BUILD_VERSION)
            .as("templating-maven-plugin must substitute ${project.version}")
            .matches("\\d+\\.\\d+\\.\\d+(-SNAPSHOT)?");
    }

    @Test
    void build_timestamp_is_an_iso_8601_UTC_instant() {
        assertThat(BuildInfo.BUILD_TIMESTAMP)
            .as("templating-maven-plugin must substitute ${build.timestamp}")
            .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z");
    }

    @Test
    void build_commit_is_abbrev_hex_or_unknown() {
        // git-commit-id-maven-plugin produces a 12-char abbrev on a normal
        // checkout; on a shallow tarball checkout the pom's default
        // ("unknown") survives. Both are acceptable at this layer.
        assertThat(BuildInfo.BUILD_COMMIT)
            .as("commit must be either the 12-char git abbrev or the 'unknown' fallback")
            .matches("[0-9a-f]{12}|unknown");
    }

    @Test
    void embeddedLicencePubFingerprint_isComputed_forTheBakedInPubKey() {
        String fp = BuildInfo.embeddedLicencePubFingerprint();
        assertThat(fp)
            .as("the engine ships with a baked-in /docflow.pub; fingerprint must be computable")
            .isNotNull()
            .matches("[0-9a-f]{64}");
    }

    @Test
    void embeddedModulePubFingerprint_isComputed_forTheBakedInModuleKey() {
        String fp = BuildInfo.embeddedModulePubFingerprint();
        assertThat(fp)
            .as("the engine ships with a baked-in /docflow-module.pub; fingerprint must be computable")
            .isNotNull()
            .matches("[0-9a-f]{64}");
    }

    @Test
    void test_pub_fingerprint_default_isBlank_soDevBuildsDontTrip_startupGate() {
        // The CI release pipeline sets this via -Ddocflow.test.pub.fingerprint=<sha>;
        // in local / snapshot builds the property is empty and the startup
        // gate in EngineApplication.refuseStartIfTestKeyEmbedded is a no-op.
        assertThat(BuildInfo.TEST_PUB_FINGERPRINT)
            .as("local builds must leave the blocklist empty")
            .isEqualTo("");
    }
}
