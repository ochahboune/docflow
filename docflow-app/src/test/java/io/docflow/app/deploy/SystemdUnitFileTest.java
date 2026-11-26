package io.docflow.app.deploy;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Validates the systemd unit file at src/main/deploy/docflow.service.
 * WEAK 6.6: an automated test must verify the service descriptor is well-formed.
 */
class SystemdUnitFileTest {

    private static final Path SERVICE_FILE = Paths.get(
            "src/main/deploy/docflow.service");

    private String content() throws IOException {
        assertThat(SERVICE_FILE).as("systemd unit file must exist at " + SERVICE_FILE).exists();
        return Files.readString(SERVICE_FILE);
    }

    @Test
    void service_file_has_unit_section() throws IOException {
        assertThat(content()).contains("[Unit]");
    }

    @Test
    void service_file_has_service_section() throws IOException {
        assertThat(content()).contains("[Service]");
    }

    @Test
    void service_file_has_install_section() throws IOException {
        assertThat(content()).contains("[Install]");
    }

    @Test
    void service_file_declares_description() throws IOException {
        assertThat(content()).contains("Description=");
    }

    @Test
    void service_file_declares_exec_start() throws IOException {
        assertThat(content()).contains("ExecStart=");
    }

    @Test
    void service_file_uses_non_root_user() throws IOException {
        // Must NOT run as root; must have User= directive set to a non-root account
        String c = content();
        assertThat(c).contains("User=");
        assertThat(c).doesNotContain("User=root");
    }

    @Test
    void service_file_enables_restart_on_failure() throws IOException {
        assertThat(content()).contains("Restart=on-failure");
    }

    @Test
    void service_file_has_no_new_privileges_hardening() throws IOException {
        assertThat(content()).contains("NoNewPrivileges=true");
    }

    @Test
    void service_file_has_wanted_by_multi_user_target() throws IOException {
        assertThat(content()).contains("WantedBy=multi-user.target");
    }
}
