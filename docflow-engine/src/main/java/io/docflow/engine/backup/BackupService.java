package io.docflow.engine.backup;

import io.docflow.engine.util.Zones;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.*;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Daily automatic + on-demand backup of the three stateful bits that
 * survive an upgrade:
 *
 * <ul>
 *   <li>the H2 file DB ({@code data/sequences.mv.db}) — via the H2
 *       {@code BACKUP TO} command, which produces a consistent snapshot
 *       while the engine keeps serving;</li>
 *   <li>every file under {@code output/}</li>
 *   <li>the installed {@code data/licence.json}</li>
 * </ul>
 *
 * <p>Snapshots land in {@code docflow.backups-dir} (defaults to
 * {@code data/backups/}). The last 30 are kept; older ones are pruned
 * atomically after each successful backup. The destination is configurable
 * so an operator can point it at another drive without rebuilding.</p>
 *
 * <p>Restore is operator-initiated via {@code POST /api/v1/backup/restore}
 * (see {@link io.docflow.engine.web.BackupController}): the engine refuses
 * to take new writes (503 on /issue + /cancel), swaps the files, releases
 * every H2 connection, and finally returns 200 — the JVM restarts itself
 * via an {@code exit(100)} so a wrapper script (Docflow.exe, run-engine.sh)
 * re-launches a clean process pointing at the restored data dir.</p>
 */
@Component
public class BackupService {

    private static final Logger log = LoggerFactory.getLogger(BackupService.class);

    public static final int KEEP = 30;

    private final Path     dataDir;
    private final Path     outputDir;
    private final Path     backupsDir;
    private final String   jdbcUrl;

    private volatile boolean readOnlyForRestore = false;

    /** Autowired lazily so we can close() the whole app at relaunch time. */
    @Autowired private ConfigurableApplicationContext appContext;

    public BackupService(
            @Value("${docflow.data-dir:./data}") String dataDir,
            @Value("${docflow.output-dir:./output}") String outputDir,
            @Value("${docflow.backups-dir:}") String backupsDirOverride) throws IOException {
        this.dataDir   = Path.of(dataDir).toAbsolutePath();
        this.outputDir = Path.of(outputDir).toAbsolutePath();
        this.backupsDir = backupsDirOverride.isBlank()
            ? this.dataDir.resolve("backups")
            : Path.of(backupsDirOverride).toAbsolutePath();
        Files.createDirectories(this.backupsDir);
        this.jdbcUrl = "jdbc:h2:file:" + this.dataDir.resolve("sequences") + ";AUTO_SERVER=TRUE";
    }

    public boolean restoreInProgress() { return readOnlyForRestore; }

    public record Result(String file, long bytes) {}

    /** Daily at 03:30 server time. */
    @Scheduled(cron = "0 30 3 * * *")
    public void dailyBackup() {
        try { takeBackup("auto"); }
        catch (Exception e) { log.warn("Daily backup failed: {}", e.getMessage(), e); }
    }

    /** Snapshot everything + prune older than {@value #KEEP}. */
    public synchronized Result takeBackup(String tag) throws Exception {
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .withZone(Zones.app()).format(ZonedDateTime.now(Zones.app()));
        String name = "docflow-" + tag + "-" + stamp + ".zip";
        Path zip = backupsDir.resolve(name);

        // Step 1 — H2 online backup into a tmp .zip just under backupsDir.
        Path h2Snapshot = backupsDir.resolve("tmp-" + stamp + ".h2.zip");
        try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement s = c.createStatement()) {
            s.execute("BACKUP TO '" + h2Snapshot.toAbsolutePath()
                .toString().replace("'", "''") + "'");
        }

        // Step 2 — bundle h2 + output/ + licence.json into one zip.
        try (var out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("h2/sequences.zip"));
            Files.copy(h2Snapshot, out);
            out.closeEntry();
            Path licence = dataDir.resolve("licence.json");
            if (Files.exists(licence)) {
                out.putNextEntry(new ZipEntry("licence.json"));
                Files.copy(licence, out);
                out.closeEntry();
            }
            if (Files.exists(outputDir)) {
                try (Stream<Path> paths = Files.walk(outputDir)) {
                    for (Path p : (Iterable<Path>) paths::iterator) {
                        if (Files.isDirectory(p)) continue;
                        String entry = "output/" + outputDir.relativize(p).toString()
                            .replace('\\', '/');
                        out.putNextEntry(new ZipEntry(entry));
                        Files.copy(p, out);
                        out.closeEntry();
                    }
                }
            }
        } finally {
            Files.deleteIfExists(h2Snapshot);
        }

        long bytes = Files.size(zip);
        prune();
        log.info("Backup written: {} ({} bytes)", zip.getFileName(), bytes);
        return new Result(zip.toString(), bytes);
    }

    /** Keep the 30 most recent, delete the rest. */
    private void prune() throws IOException {
        List<Path> zips = new ArrayList<>();
        try (Stream<Path> s = Files.list(backupsDir)) {
            s.filter(p -> p.getFileName().toString().endsWith(".zip"))
             .forEach(zips::add);
        }
        zips.sort(Comparator.<Path, Long>comparing(p -> {
            try { return Files.getLastModifiedTime(p).toMillis(); }
            catch (IOException e) { return 0L; }
        }).reversed());
        for (int i = KEEP; i < zips.size(); i++) {
            try { Files.deleteIfExists(zips.get(i)); } catch (IOException ignored) {}
        }
    }

    /** List backup files newest-first with a size + timestamp. */
    public List<Map<String, Object>> list() throws IOException {
        List<Map<String, Object>> out = new ArrayList<>();
        var ts = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(Zones.app());
        try (Stream<Path> s = Files.list(backupsDir)) {
            s.filter(p -> p.getFileName().toString().endsWith(".zip"))
             .sorted(Comparator.<Path, Long>comparing(p -> {
                 try { return Files.getLastModifiedTime(p).toMillis(); }
                 catch (IOException e) { return 0L; }
             }).reversed())
             .forEach(p -> {
                 try {
                     Map<String, Object> m = new LinkedHashMap<>();
                     m.put("name",   p.getFileName().toString());
                     m.put("bytes",  Files.size(p));
                     m.put("takenAt", ts.format(Files.getLastModifiedTime(p).toInstant()));
                     out.add(m);
                 } catch (IOException ignored) {}
             });
        }
        return out;
    }

    /** Restore a backup zip in place. Marks the service read-only, deletes
     *  the current H2 + output + licence, unzips the archive, and signals
     *  the caller to restart the JVM (via {@link System#exit(int)} with
     *  code 100 — wrapper scripts treat 100 as "please relaunch me"). */
    public synchronized void restore(String name) throws Exception {
        Path zip = backupsDir.resolve(name);
        if (!Files.exists(zip)) throw new IllegalArgumentException("Backup introuvable : " + name);

        readOnlyForRestore = true;
        try {
            // Stop H2 cleanly so the files aren't mmap-pinned.
            try (Connection c = DriverManager.getConnection(jdbcUrl, "sa", "");
                 Statement s = c.createStatement()) {
                s.execute("SHUTDOWN");
            } catch (Exception shutdownFail) {
                // May already be closed.
            }
            // Wipe existing stateful files.
            deleteIfExists(dataDir.resolve("sequences.mv.db"));
            deleteIfExists(dataDir.resolve("sequences.trace.db"));
            deleteIfExists(dataDir.resolve("licence.json"));
            deleteTree(outputDir);
            Files.createDirectories(outputDir);

            try (var in = new java.util.zip.ZipInputStream(Files.newInputStream(zip))) {
                ZipEntry e;
                while ((e = in.getNextEntry()) != null) {
                    if (e.isDirectory()) continue;
                    Path out;
                    if (e.getName().startsWith("h2/")) {
                        // Extract into a staging file, then let H2 unpack it.
                        Path staging = backupsDir.resolve("tmp-restore.h2.zip");
                        Files.copy(in, staging, StandardCopyOption.REPLACE_EXISTING);
                        org.h2.tools.Restore.execute(staging.toString(),
                            dataDir.toString(), "sequences");
                        Files.deleteIfExists(staging);
                        continue;
                    } else if (e.getName().startsWith("output/")) {
                        out = outputDir.resolve(e.getName().substring("output/".length()));
                    } else if ("licence.json".equals(e.getName())) {
                        out = dataDir.resolve("licence.json");
                    } else {
                        continue;
                    }
                    Files.createDirectories(out.getParent());
                    Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } finally {
            readOnlyForRestore = false;
        }
        // Self-relaunch: jpackage's Docflow.exe launcher does NOT re-exec on
        // any exit code, so if we only called System.exit(100) the engine
        // would stay down. Instead:
        //   1. Spawn the fresh launcher process with the restart marker so
        //      it skips the single-instance probe (otherwise it would see
        //      US still alive on the port and open a browser tab + exit).
        //   2. Close the Spring context ourselves (releases the HTTP port
        //      and all H2 connections cleanly) so the child can bind without
        //      a race.
        //   3. Exit with code 100 — belt-and-braces for a wrapper that
        //      might also watch exit codes in the future.
        log.info("Restore from {} complete. Spawning fresh launcher before context shutdown.", name);
        spawnRelaunch();
        final ConfigurableApplicationContext ctx = appContext;
        new Thread(() -> {
            try { Thread.sleep(400); } catch (InterruptedException ignored) {}
            try { if (ctx != null) ctx.close(); } catch (Exception ignored) {}
            try { Thread.sleep(400); } catch (InterruptedException ignored) {}
            System.exit(100);
        }, "docflow-restart").start();
    }

    /** Find the Windows launcher (Docflow.exe) in the bundle root; fall back
     *  to re-execing the JVM with the current command line (Linux dev / zip
     *  portable without an installer). */
    private void spawnRelaunch() {
        try {
            // 1. Preferred: jpackage.app-path (set by Docflow.exe launcher).
            String appPath = System.getProperty("jpackage.app-path");
            if (appPath != null && !appPath.isBlank()) {
                detachAndStart(appPath);
                return;
            }
            // 2. Walk up from the jar location looking for Docflow.exe (Windows
            //    portable + installed) or ./Docflow (Linux app-image).
            Path dir = findBundleRoot();
            if (dir != null) {
                Path exe = dir.resolve("Docflow.exe");
                if (Files.exists(exe)) { detachAndStart(exe.toString()); return; }
                Path nix = dir.resolve("Docflow");
                if (Files.exists(nix) && Files.isExecutable(nix)) { detachAndStart(nix.toString()); return; }
            }
            // 3. Fallback: re-exec the JVM with the current args. Enough for
            //    Linux dev (java -jar docflow-engine.jar …).
            java.util.List<String> cmd = new java.util.ArrayList<>();
            cmd.add(ProcessHandle.current().info().command().orElse("java"));
            ProcessHandle.current().info().arguments().ifPresent(a ->
                java.util.Collections.addAll(cmd, a));
            detachAndStartCmd(cmd);
        } catch (Exception e) {
            log.warn("Could not spawn relaunch process: {}", e.getMessage());
        }
    }

    private Path findBundleRoot() {
        try {
            Path self = Path.of(getClass().getProtectionDomain()
                .getCodeSource().getLocation().toURI());
            Path dir = self.getParent();
            while (dir != null) {
                if (Files.isDirectory(dir.resolve("mappings"))) return dir;
                dir = dir.getParent();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void detachAndStart(String exe) throws IOException {
        detachAndStartCmd(java.util.List.of(exe));
    }

    private void detachAndStartCmd(java.util.List<String> cmd) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(cmd)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD);
        // Inherit all docflow.* system properties so the child points at
        // the same data-dir / licence file / port — else the fresh JVM
        // would fall back to defaults. Pass the restart marker
        // `--docflow.single-instance.mode=restore` so the child waits
        // for the parent's file lock to be released by the OS and then
        // takes it (rather than disabling the single-instance check
        // outright, which would silently allow two engines on the same
        // data-dir if the parent survived an attempted exit).
        if (!cmd.isEmpty() && (cmd.get(0).endsWith("java") || cmd.get(0).endsWith("java.exe"))) {
            java.util.List<String> extended = new java.util.ArrayList<>();
            extended.add(cmd.get(0));
            System.getProperties().forEach((k, v) -> {
                String key = k.toString();
                if (key.startsWith("docflow.") || key.equals("server.port")) {
                    extended.add("-D" + key + "=" + v);
                }
            });
            extended.add("-Ddocflow.single-instance.mode=restore");
            extended.addAll(cmd.subList(1, cmd.size()));
            pb.command(extended);
        } else {
            // Docflow.exe launcher: pass the restart marker as an arg;
            // EngineApplication.mirrorDocflowArgsToSystemProperties
            // promotes it to a system property before the single-
            // instance gate runs.
            java.util.List<String> extended = new java.util.ArrayList<>(cmd);
            extended.add("--docflow.single-instance.mode=restore");
            pb.command(extended);
        }
        pb.start();
    }

    private static void deleteIfExists(Path p) throws IOException {
        if (Files.exists(p)) Files.delete(p);
    }
    private static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (Stream<Path> paths = Files.walk(p)) {
            paths.sorted(Comparator.reverseOrder())
                 .forEach(x -> { try { Files.deleteIfExists(x); } catch (IOException ignored) {} });
        }
    }
}
