package io.docflow.engine;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Smoke checks on the build-time constants so a drift (e.g. nobody wired
 *  the Maven filter) surfaces before a release. */
class BuildInfoTest {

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
