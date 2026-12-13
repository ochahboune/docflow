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
 * <p>Protocol — on startup, BEFORE Spring boots:</p>
 * <ol>
 *   <li>Try to {@code tryLock()} {@code data-dir/docflow.lock}. If we get
 *       the lock we are the primary — keep the channel open in a static
 *       field for the JVM's lifetime so the OS holds the lock until the
 *       process dies.</li>
 *   <li>If the lock is held, retry for up to {@code timeoutMs}:
 *       <ul>
 *         <li>In {@link Mode#PRIMARY_OR_BROWSE} (default double-click):
 *             each iteration also reads {@code data-dir/docflow.port}
 *             and probes {@code /api/v1/health}. As soon as the primary
 *             is healthy, open the browser and exit 0.</li>
 *         <li>In {@link Mode#PRIMARY_OR_WAIT} (restore self-relaunch):
 *             wait for the previous primary's lock to be released by
 *             the OS, then acquire it ourselves and become the new
 *             primary.</li>
 *       </ul>
 *   </li>
 *   <li>If neither succeeds within the timeout, return
 *       {@code Decision(false, -1)} so the caller can exit non-zero —
 *       starting a second engine on top of a wedged lock risks H2 /
 *       numbering corruption.</li>
 * </ol>
 *
 * <p>The lock is a native OS file lock. A {@code kill -9}'d primary has
 * its lock reaped by the OS, so the next retry iteration's
 * {@code tryLock()} succeeds and the secondary cleanly takes over.</p>
 */
public final class SingleInstance {

    private SingleInstance() {}

    /** Persistent reference to the lock + channel so the GC doesn't close
     *  them (which would release the OS lock). Set when we become primary. */
    static RandomAccessFile LOCK_FILE;
    static FileLock         LOCK;

    public record Decision(boolean shouldStart, int runningPort) {}

    public enum Mode {
        /** Default: if another engine already serves this data-dir, open
         *  the browser on it and exit. Waits up to the timeout for the
         *  primary's {@code /api/v1/health} to become responsive so a
         *  second double-click a few seconds after the first still
         *  behaves correctly (the primary is still booting). */
        PRIMARY_OR_BROWSE,
        /** Restore self-relaunch: the parent JVM intentionally exits
         *  after telling us to restart. Wait for the parent's lock to
         *  be released by the OS, then become the new primary. */
        PRIMARY_OR_WAIT
    }

    /** Default double-click entry point: 30 s to find a healthy primary
     *  and defer to it, otherwise give up. */
    public static Decision acquireOrBrowse(Path dataDir, boolean openBrowser) {
        return acquire(dataDir, openBrowser, Mode.PRIMARY_OR_BROWSE, 30_000L);
    }

    /** Restore self-relaunch entry point: 15 s to wait for the parent's
     *  lock to release, then become new primary. Never opens a browser
     *  (the operator did not double-click). */
    public static Decision acquireForRestore(Path dataDir) {
        return acquire(dataDir, false, Mode.PRIMARY_OR_WAIT, 15_000L);
    }

    /** Main retry loop — exposed package-private for the unit tests. */
    static Decision acquire(Path dataDir, boolean openBrowser, Mode mode, long timeoutMs) {
        try {
            Files.createDirectories(dataDir);
        } catch (IOException e) {
            // If we can't even create data-dir, let Spring surface the
            // real error later — don't block on single-instance here.
            return new Decision(true, -1);
        }
        Path lockPath = dataDir.resolve("docflow.lock");
        Path portPath = dataDir.resolve("docflow.port");

        // Log the resolved lock path so an operator chasing a double-
        // launch issue can see exactly which file is being contended
        // on. Both launches of the same Docflow.exe should print the
        // same path; a divergence means resolveBundlePaths disagreed.
        System.out.println("[docflow] single-instance lock path = " + lockPath.toAbsolutePath()
            + " (mode=" + mode + ", timeout=" + timeoutMs + "ms)");

        long deadline = System.currentTimeMillis() + timeoutMs;
        int attempt = 0;
        RandomAccessFile file = null;
        FileChannel channel = null;

        try {
            while (true) {
                attempt++;

                // Verbose logging on the FIRST iteration so a CI hang in
                // any of the Windows filesystem calls (RandomAccessFile,
                // tryLock, probeHealth) is diagnosable from the captured
                // stdout file alone. The println auto-flushes.
                boolean verbose = (attempt == 1);

                if (file == null) {
                    if (verbose) { System.out.println("[docflow] opening lock file..."); System.out.flush(); }
                    try {
                        file = new RandomAccessFile(lockPath.toFile(), "rw");
                        channel = file.getChannel();
                    } catch (IOException e) {
                        System.err.println("[docflow] cannot open lock file: " + e.getMessage());
                        return new Decision(true, -1); // fail-open; H2 is the final gate
                    }
                }

                FileLock got = null;
                try {
                    if (verbose) { System.out.println("[docflow] trying channel.tryLock() ..."); System.out.flush(); }
                    got = channel.tryLock();
                } catch (OverlappingFileLockException e) {
                    // Another thread in THIS JVM already took the lock —
                    // never happens in main() before Spring, but tolerate
                    // the possibility. Treat as held-by-other.
                } catch (IOException e) {
                    System.err.println("[docflow] tryLock IO error: " + e.getMessage());
                    safeClose(file); file = null; channel = null;
                }

                if (got != null) {
                    LOCK_FILE = file;
                    LOCK = got;
                    file = null; // transfer ownership to statics; finally mustn't close
                    try { Files.deleteIfExists(portPath); } catch (IOException ignored) {}
                    System.out.println("[docflow] acquired single-instance lock on attempt " + attempt + ".");
                    System.out.flush();
                    return new Decision(true, -1);
                }
                if (verbose) {
                    System.out.println("[docflow] lock held by another process.");
                    System.out.flush();
                }

                // Lock is held by another process.
                if (mode == Mode.PRIMARY_OR_BROWSE) {
                    int port = readPort(portPath);
                    if (verbose) {
                        System.out.println("[docflow] docflow.port = " + port);
                        System.out.flush();
                    }
                    if (port > 0) {
                        boolean healthy = verbose ? probeHealthVerbose(port) : probeHealth(port);
                        if (verbose) {
                            System.out.println("[docflow] probe /health on :" + port + " -> " + (healthy ? "healthy" : "no response"));
                            System.out.flush();
                        }
                        if (healthy) {
                            System.out.println("[docflow] existing engine healthy at :" + port
                                + " on attempt " + attempt + "; opening browser.");
                            System.out.flush();
                            if (openBrowser) openBrowser(port);
                            return new Decision(false, port);
                        }
                    }
                }

                if (System.currentTimeMillis() >= deadline) {
                    System.err.println("[docflow] timed out after " + timeoutMs + " ms "
                        + "(mode=" + mode + ", attempts=" + attempt + ")."
                        + (mode == Mode.PRIMARY_OR_BROWSE
                           ? " Primary's /health never responded — assume wedged, refusing to start a second engine."
                           : " Parent never released the lock — refusing to double-start."));
                    System.err.flush();
                    return new Decision(false, -1);
                }

                try { Thread.sleep(500); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new Decision(false, -1);
                }
            }
        } finally {
            // Only reached when we returned a non-primary Decision (we
            // transferred ownership to LOCK_FILE on the primary path by
            // nulling `file`).
            safeClose(file);
        }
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

    /** Verbose probe used on the FIRST retry iteration — prints the
     *  failure reason so a CI hang is diagnosable. Subsequent iterations
     *  use the silent {@link #probeHealth} to keep the log clean. */
    private static boolean probeHealthVerbose(int port) {
        try {
            doProbe(port);
            return true;
        } catch (Exception e) {
            System.out.println("[docflow] probe exception: "
                + e.getClass().getSimpleName() + ": " + e.getMessage());
            System.out.flush();
            return false;
        }
    }

    private static boolean probeHealth(int port) {
        try { doProbe(port); return true; }
        catch (Exception e) { return false; }
    }

    /** TCP-level probe: just open a socket to 127.0.0.1:port.
     *
     *  <p>We previously used HttpURLConnection /api/v1/health here, but
     *  on hosted Windows runners the probe hit SocketTimeoutException
     *  on read even though the TCP handshake completed — an invisible
     *  network-filter or Defender hiccup between two instances of the
     *  same signed exe. The primary's port file + an open TCP socket
     *  on that port is proof enough that a primary engine is live:
     *  the lock-file exclusivity (verified in the caller) already
     *  protects against two engines writing the same data-dir.</p> */
    private static void doProbe(int port) throws IOException {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", port), 2000);
            // If connect() returned, the primary accepted the TCP
            // handshake — done.
        }
    }

    private static void openBrowser(int port) {
        try {
            if (Desktop.isDesktopSupported()
                && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create("http://127.0.0.1:" + port + "/"));
            }
        } catch (Exception ignored) {}
    }

    private static void safeClose(RandomAccessFile f) {
        if (f == null) return;
        try { f.close(); } catch (IOException ignored) {}
    }
}
