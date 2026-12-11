package io.docflow.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** Unit tests for the lock-file side of {@link SingleInstance}. The
 *  browser-redirect side is exercised by the Windows CI smoke, which
 *  launches Docflow.exe a second time and asserts only one engine runs. */
class SingleInstanceTest {

    @Test
    void firstCaller_acquiresTheLock(@TempDir Path data) throws Exception {
        SingleInstance.Decision d = SingleInstance.acquireOrBrowse(data, false);
        assertThat(d.shouldStart()).isTrue();
        assertThat(Files.exists(data.resolve("docflow.lock"))).isTrue();
        // clean up for next test
        SingleInstance.LOCK.release();
        SingleInstance.LOCK_FILE.close();
    }

    @Test
    void publishedPort_isReadable_byTheNextProbe(@TempDir Path data) throws Exception {
        SingleInstance.publishPort(data, 8083);
        assertThat(Files.readString(data.resolve("docflow.port")).trim())
            .isEqualTo("8083");
    }

    @Test
    void whenLockHeldButPortMissing_shouldStart_cleansStaleLock(
            @TempDir Path data) throws Exception {
        // Simulate a crashed previous instance: a lock file sits around but
        // nobody is holding a fcntl lock on it.
        Files.writeString(data.resolve("docflow.lock"), "");
        SingleInstance.Decision d = SingleInstance.acquireOrBrowse(data, false);
        // Stale lock → we proceed to boot (the H2 file-lock is the real gate).
        assertThat(d.shouldStart()).isTrue();
        if (SingleInstance.LOCK != null) {
            SingleInstance.LOCK.release();
            SingleInstance.LOCK_FILE.close();
        }
    }
}
