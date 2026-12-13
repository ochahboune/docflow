package io.docflow.engine;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The startup gate that refuses to boot a release build with the CI test
 *  key embedded. The gate reads {@link BuildInfo#RELEASE_BUILD} and
 *  {@link BuildInfo#TEST_PUB_FINGERPRINT}; neither is runtime-settable, so
 *  we exercise it indirectly via the embedded /docflow.pub.
 *
 *  <p>Local build defaults (dev + blank fingerprint) must be a no-op so the
 *  test suite can start normally. The positive case (would-exit-86) is
 *  proved separately by the release-build integration smoke.</p>
 */
class RefuseStartIfTestKeyTest {

    @Test
    void refuseStart_isNoOp_inADevBuildWithBlankFingerprint() {
        // Pre-condition for this test class: both local flags at defaults.
        assertThat(BuildInfo.RELEASE_BUILD).isFalse();
        assertThat(BuildInfo.TEST_PUB_FINGERPRINT).isEmpty();

        // Must not throw / exit — the engine starts fine in a dev build.
        EngineApplication.refuseStartIfTestKeyEmbedded();
    }
}
