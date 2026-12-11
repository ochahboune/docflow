package io.docflow.engine;

import java.awt.Desktop;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.*;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/**
 * Prevents a second JVM from running the engine twice against the same
 * {@code data-dir}. On double-click the user's expectation is "open the
 * running Docflow", not "spin up a second Tomcat and lose two hours to
 * H2 lock contention".
 *
 * <p>Protocol — on startup, before Spring boots:</p>
 * <ol>
 *   <li>Try to {@code tryLock()} {@code data-dir/docflow.lock}. If the
 *       lock is taken, the engine is already running.</li>
 *   <li>Read {@code data-dir/docflow.port} and probe
 *       {@code http://localhost:PORT/api/v1/health}. If healthy,
 *       {@code Desktop.browse()} it and {@code System.exit(0)}.</li>
 *   <li>If the port is stale (nobody answers), delete the stale files and
 *       continue booting — the previous engine crashed without cleaning up.</li>
 * </ol>
 *
 * <p>The lock is a native OS file lock, so it survives a JVM crash
 * (released automatically by the OS).</p>
 */
public final class SingleInstance {

    private SingleInstance() {}

    /** Persistent reference to the lock + channel so the GC doesn't close
     *  them (which would release the OS lock). */
    static RandomAccessFile LOCK_FILE;
    static FileLock         LOCK;

    public record Decision(boolean shouldStart, int runningPort) {}

    public static Decision acquireOrBrowse(Path dataDir, boolean openBrowser) {
        try {
            Files.createDirectories(dataDir);
        } catch (IOException e) {
            // If we can't even create data-dir, let Spring surface the
            // real error later — don't block on single-instance here.
            return new Decision(true, -1);
        }
        Path lockPath = dataDir.resolve("docflow.lock");
        Path portPath = dataDir.resolve("docflow.port");
        try {
            LOCK_FILE = new RandomAccessFile(lockPath.toFile(), "rw");
            LOCK = LOCK_FILE.getChannel().tryLock();
            if (LOCK != null) {
                // We own the lock → we are the ONLY engine. Clean up stale port
                // file so the next instance's probe is deterministic.
                Files.deleteIfExists(portPath);
                return new Decision(true, -1);
            }
        } catch (OverlappingFileLockException e) {
            // Another engine in this same JVM already took the lock — treat
            // as taken.
        } catch (IOException e) {
            // Filesystem refused the lock. Carry on — single-instance is
            // best-effort, correctness gates are elsewhere (H2 lock, etc.).
            return new Decision(true, -1);
        }

        // Lock is held by someone else. Try to find their port + ping health.
        int port = readPort(portPath);
        if (port > 0 && probeHealth(port)) {
            if (openBrowser) openBrowser(port);
            return new Decision(false, port);
        }
        // Stale lock — the previous JVM crashed without releasing. OS
        // normally reaps the lock on process death, so reaching here means
        // same user, same session, plus a very recent crash. Delete the
        // files and take the lock on the next attempt. We don't retry here
        // — just tell the caller to proceed; the H2 file-lock is the real
        // final gate against two writers.
        try {
            if (LOCK_FILE != null) { LOCK_FILE.close(); LOCK_FILE = null; }
            Files.deleteIfExists(lockPath);
        } catch (IOException ignored) {}
        return new Decision(true, -1);
    }

    /** Called from Spring once the engine has bound its port, so the next
     *  instance can probe + redirect. */
    public static void publishPort(Path dataDir, int port) {
        try {
            Files.writeString(dataDir.resolve("docflow.port"),
                Integer.toString(port), StandardCharsets.UTF_8);
        } catch (IOException ignored) {}
    }

    private static int readPort(Path portPath) {
        try {
            if (!Files.exists(portPath)) return -1;
            return Integer.parseInt(Files.readString(portPath).trim());
        } catch (Exception e) { return -1; }
    }

    private static boolean probeHealth(int port) {
        try {
            URI uri = URI.create("http://localhost:" + port + "/api/v1/health");
            HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
            c.setRequestMethod("GET");
            c.setConnectTimeout(800);
            c.setReadTimeout(800);
            int code = c.getResponseCode();
            c.disconnect();
            return code == 200;
        } catch (IOException e) { return false; }
    }

    private static void openBrowser(int port) {
        try {
            if (Desktop.isDesktopSupported()
                && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create("http://localhost:" + port + "/"));
            }
        } catch (Exception ignored) {}
    }
}
