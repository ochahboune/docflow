package io.docflow.api.keystore;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KeyLocationWarningsTest {

    @Test
    void cloudSyncedFolder_inPath_triggers_warning() {
        // The actual drive layout doesn't matter — the matcher operates on
        // the string path alone, so we can test deterministically on any OS.
        List<String> w = KeyLocationWarnings.warningsFor(
            Path.of("/home/op/OneDrive/keys/prod.priv.pem"));
        assertThat(w).as("OneDrive segment must trigger a warning")
            .anyMatch(s -> s.contains("synchronisé") && s.contains("OneDrive"));
    }

    @Test
    void dropbox_triggers_warning_case_insensitive() {
        List<String> w = KeyLocationWarnings.warningsFor(
            Path.of("/Users/op/dropbox/secrets/prod.priv.pem"));
        assertThat(w).anyMatch(s -> s.contains("synchronisé") && s.contains("Dropbox"));
    }

    @Test
    void googleDrive_variant_triggers_warning() {
        List<String> w = KeyLocationWarnings.warningsFor(
            Path.of("/home/op/GoogleDrive/keys/prod.priv.pem"));
        assertThat(w).anyMatch(s -> s.contains("synchronisé") && s.contains("Google"));
    }

    @Test
    void regularLocalFolder_withNoCloudMarker_doesNotTrigger_cloudWarning() {
        // May still trigger a system-drive/home warning on this OS, but no
        // cloud-sync warning should fire for a plain keys/ directory.
        List<String> w = KeyLocationWarnings.warningsFor(
            Path.of("/media/usb/docflow-keys/prod.priv.pem"));
        assertThat(w).noneMatch(s -> s.contains("synchronisé"));
    }

    @Test
    void removableMedia_isSilent_underUnixMountPoints() {
        // On Linux, /media/usb/… and /mnt/… and /run/media/… should produce
        // zero warnings — the whole point of the prompt is to steer the
        // operator here.
        assertThat(KeyLocationWarnings.warningsFor(Path.of("/media/usb/docflow/prod.priv.pem")))
            .isEmpty();
        assertThat(KeyLocationWarnings.warningsFor(Path.of("/mnt/sdcard/docflow/prod.priv.pem")))
            .isEmpty();
        assertThat(KeyLocationWarnings.warningsFor(Path.of("/run/media/op/USB/prod.priv.pem")))
            .isEmpty();
    }

    @Test
    void falsePositive_pathWithMarkerInsideALongerName_doesNotMatch() {
        // "dropboxish" must not look like Dropbox.
        List<String> w = KeyLocationWarnings.warningsFor(
            Path.of("/media/usb/dropboxish-folder/prod.priv.pem"));
        assertThat(w).noneMatch(s -> s.contains("Dropbox"));
    }

    @Test
    void nullInput_yields_emptyList_noThrow() {
        assertThat(KeyLocationWarnings.warningsFor(null)).isEmpty();
    }
}
