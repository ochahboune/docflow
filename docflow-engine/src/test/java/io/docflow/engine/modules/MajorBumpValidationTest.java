package io.docflow.engine.modules;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Unit-level guards around the "à valider" major-version gate: only MAJOR
 *  bumps flip the flag; patch / minor bumps do not. */
class MajorBumpValidationTest {

    @Test
    void majorBump_true_whenMajorStrictlyIncreases() {
        assertThat(ModuleInstallService.isMajorBump("1.0.0", "2.0.0")).isTrue();
        assertThat(ModuleInstallService.isMajorBump("1.5.3", "2.0.0")).isTrue();
        assertThat(ModuleInstallService.isMajorBump("9.0.0", "10.0.0")).isTrue();
    }

    @Test
    void majorBump_false_whenOnlyMinorOrPatchChanges() {
        assertThat(ModuleInstallService.isMajorBump("1.0.0", "1.0.1")).isFalse();
        assertThat(ModuleInstallService.isMajorBump("1.0.0", "1.1.0")).isFalse();
        assertThat(ModuleInstallService.isMajorBump("1.5.3", "1.5.4")).isFalse();
    }

    @Test
    void majorBump_false_onDowngrade_orEqualOrGarbage() {
        assertThat(ModuleInstallService.isMajorBump("2.0.0", "1.0.0")).isFalse();
        assertThat(ModuleInstallService.isMajorBump("2.0.0", "2.0.0")).isFalse();
        assertThat(ModuleInstallService.isMajorBump("garbage", "2.0.0")).isFalse();
        assertThat(ModuleInstallService.isMajorBump("1.0.0", "garbage")).isFalse();
    }
}
