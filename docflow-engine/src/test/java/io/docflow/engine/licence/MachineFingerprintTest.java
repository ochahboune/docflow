package io.docflow.engine.licence;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The real stability-across-launches check runs in CI's install-cycle
 *  script against the obfuscated jar — two Docflow.exe launches, both
 *  must observe the same fingerprint. Here we only assert the local
 *  contract: same JVM, two calls, same answer; shape of the returned
 *  string is either {@code sha256:…} or the {@link MachineFingerprint#UNKNOWN}
 *  sentinel. */
class MachineFingerprintTest {

    @Test
    void compute_isStable_withinTheSameJvm() {
        String first  = MachineFingerprint.compute();
        String second = MachineFingerprint.compute();
        assertThat(second).isEqualTo(first);
    }

    @Test
    void compute_returnsSha256PrefixOrUnknownSentinel() {
        String fp = MachineFingerprint.compute();
        assertThat(fp)
            .as("fingerprint is either sha256:<base64> or UNKNOWN; never null or empty")
            .isNotNull()
            .isNotEmpty();
        assertThat(fp)
            .satisfiesAnyOf(
                v -> assertThat(v).startsWith("sha256:"),
                v -> assertThat(v).isEqualTo(MachineFingerprint.UNKNOWN));
    }

    @Test
    void isUnreadable_matchesUnknownSentinel() {
        boolean unreadable = MachineFingerprint.isUnreadable();
        String fp = MachineFingerprint.compute();
        assertThat(unreadable).isEqualTo(MachineFingerprint.UNKNOWN.equals(fp));
    }
}
