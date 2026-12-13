package io.docflow.engine;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** Unit tests for the lock-file side of {@link SingleInstance}. The
 *  browser-redirect side (secondary launch sees primary's /health and
 *  opens the browser) is exercised by the Windows CI smoke, which
 *  launches Docflow.exe a second time and asserts only one engine runs.
 *
 *  <p>We can still cover the lock-contention path here by taking the
 *  fcntl lock on a separate channel inside the test JVM; Java's
 *  FileLock machinery treats two channels on the same file from the
 *  same JVM as overlapping, which our {@code acquire()} catches and
 *  treats as held-by-another. The retry loop + timeout logic therefore
 *  exercises the exact code path a real second JVM would hit.</p> */
class SingleInstanceTest {

    @AfterEach
    void releasePrimary() throws Exception {
        if (SingleInstance.LOCK != null) {
            try { SingleInstance.LOCK.release(); } catch (Exception ignored) {}
            SingleInstance.LOCK = null;
        }
        if (SingleInstance.LOCK_FILE != null) {
            try { SingleInstance.LOCK_FILE.close(); } catch (Exception ignored) {}
            SingleInstance.LOCK_FILE = null;
        }
    }

    @Test
    void firstCaller_acquiresTheLock(@TempDir Path data) {
        SingleInstance.Decision d = SingleInstance.acquireOrBrowse(data, false);
        assertThat(d.shouldStart()).isTrue();
        assertThat(d.runningPort()).isEqualTo(-1);
        assertThat(Files.exists(data.resolve("docflow.lock"))).isTrue();
        assertThat(SingleInstance.LOCK).isNotNull();
        assertThat(SingleInstance.LOCK_FILE).isNotNull();
    }

    @Test
    void publishedPort_isReadable_byTheNextProbe(@TempDir Path data) throws Exception {
        SingleInstance.publishPort(data, 8083);
        assertThat(Files.readString(data.resolve("docflow.port")).trim())
            .isEqualTo("8083");
    }

    @Test
    void whenLockFileExistsButNobodyHoldsIt_proceedsAsPrimary(@TempDir Path data) throws Exception {
        // A leftover lock file from a previous JVM crash with no live
        // fcntl holder: the OS has reaped the lock, so tryLock() must
        // succeed on the first attempt.
        Files.writeString(data.resolve("docflow.lock"), "");
        SingleInstance.Decision d = SingleInstance.acquireOrBrowse(data, false);
        assertThat(d.shouldStart()).isTrue();
    }

    @Test
    void whenLockHeldAndNoHealthyPort_timesOutAndRefusesToStart(@TempDir Path data) throws Exception {
        // Simulate a wedged primary: hold the fcntl lock from this same
        // JVM via a separate channel. Our acquire() must retry for the
        // timeout window and, finding no /health on docflow.port,
        // return shouldStart=false so the caller exits non-zero.
        try (RandomAccessFile holder = new RandomAccessFile(
                data.resolve("docflow.lock").toFile(), "rw")) {
            FileLock held = holder.getChannel().tryLock();
            assertThat(held).as("test setup: fcntl lock taken").isNotNull();
            try {
                long before = System.currentTimeMillis();
                SingleInstance.Decision d = SingleInstance.acquire(
                    data, false, SingleInstance.Mode.PRIMARY_OR_BROWSE, 1500L);
                long after = System.currentTimeMillis();

                assertThat(d.shouldStart())
                    .as("refuse to double-start when lock is held and no healthy /health responds")
                    .isFalse();
                assertThat(d.runningPort()).isEqualTo(-1);
                assertThat(after - before)
                    .as("must have waited at least the configured timeout before giving up")
                    .isGreaterThanOrEqualTo(1500L);
            } finally {
                held.release();
            }
        }
    }

    @Test
    void whenLockHeldAndPortBecomesHealthy_wouldOpenBrowser_butHereProbeFails_timesOut(
            @TempDir Path data) throws Exception {
        // Port file points at a port no server is bound to: probeHealth
        // returns false every attempt. The retry loop should run to the
        // timeout, not short-circuit. This pins the semantics so a
        // regression that treats "port file present" as "primary ok"
        // would fail.
        Files.writeString(data.resolve("docflow.port"), "1");  // port 1 → closed
        try (RandomAccessFile holder = new RandomAccessFile(
                data.resolve("docflow.lock").toFile(), "rw")) {
            FileLock held = holder.getChannel().tryLock();
            assertThat(held).isNotNull();
            try {
                SingleInstance.Decision d = SingleInstance.acquire(
                    data, false, SingleInstance.Mode.PRIMARY_OR_BROWSE, 1500L);
                assertThat(d.shouldStart()).isFalse();
                assertThat(d.runningPort()).isEqualTo(-1);
            } finally {
                held.release();
            }
        }
    }

    @Test
    void restoreMode_timesOutIfParentNeverReleasesLock(@TempDir Path data) throws Exception {
        // The restore self-relaunch child uses Mode.PRIMARY_OR_WAIT and a
        // 15 s window. Here we hold the lock for the whole duration; the
        // child should return shouldStart=false after the timeout so the
        // caller can exit non-zero.
        try (RandomAccessFile holder = new RandomAccessFile(
                data.resolve("docflow.lock").toFile(), "rw")) {
            FileLock held = holder.getChannel().tryLock();
            assertThat(held).isNotNull();
            try {
                SingleInstance.Decision d = SingleInstance.acquire(
                    data, false, SingleInstance.Mode.PRIMARY_OR_WAIT, 1200L);
                assertThat(d.shouldStart()).isFalse();
            } finally {
                held.release();
            }
        }
    }

    @Test
    void restoreMode_acquiresAsSoonAsParentReleases(@TempDir Path data) throws Exception {
        // The parent releases the lock mid-wait; the child's next
        // iteration's tryLock succeeds and the child becomes the new
        // primary. We release on a daemon thread 500 ms into the
        // child's wait so the retry loop sees the transition.
        RandomAccessFile holder = new RandomAccessFile(
            data.resolve("docflow.lock").toFile(), "rw");
        FileLock held = holder.getChannel().tryLock();
        assertThat(held).isNotNull();
        Thread releaser = new Thread(() -> {
            try {
                Thread.sleep(500);
                held.release();
                holder.close();
            } catch (Exception ignored) {}
        }, "lock-releaser");
        releaser.setDaemon(true);
        releaser.start();

        long before = System.currentTimeMillis();
        SingleInstance.Decision d = SingleInstance.acquire(
            data, false, SingleInstance.Mode.PRIMARY_OR_WAIT, 5000L);
        long after = System.currentTimeMillis();

        assertThat(d.shouldStart())
            .as("child must become new primary once parent releases")
            .isTrue();
        assertThat(after - before)
            .as("acquisition must happen roughly when parent releases, not at deadline")
            .isLessThan(3000L);
    }
}
