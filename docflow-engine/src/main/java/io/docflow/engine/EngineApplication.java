package io.docflow.engine;

import io.docflow.api.render.PdfConverter;
import io.docflow.engine.cli.Cli;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;

@SpringBootApplication
@EnableScheduling    // drives LicenceService's daily @Scheduled re-check
public class EngineApplication {

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && Cli.isCliInvocation(args[0])) {
            System.exit(Cli.run(args));
        }

        // Mirror select `--docflow.*` command-line properties into system
        // properties BEFORE any of our pre-Spring code reads them. The
        // Docflow.exe launcher forwards all args straight into argv, but
        // our single-instance gate runs before Spring parses them, so a
        // `--docflow.single-instance.mode=restore` passed by
        // BackupService's restart child would otherwise be invisible.
        mirrorDocflowArgsToSystemProperties(args);

        // Bundle-path resolution has to run FIRST — the single-instance
        // lock lives under docflow.data-dir, and resolveBundlePaths is
        // what sets that property from the install location.
        resolveBundlePaths();

        // Single-instance gate — runs as EARLY as possible in main(), so
        // a second launch milliseconds after the first still contends on
        // the same file lock. Spring hasn't been touched here; nothing
        // else in this JVM has opened the lock file yet.
        //
        // Set `docflow.single-instance=false` to bypass entirely (tests
        // use per-run data-dirs where the lock would just slow them
        // down). Set `docflow.single-instance.mode=restore` to use the
        // wait-for-parent-to-release mode (BackupService's restart
        // child does this).
        boolean singleInstance = !"false".equalsIgnoreCase(
            System.getProperty("docflow.single-instance", "true"));
        if (singleInstance) {
            Path dataDir = Path.of(System.getProperty("docflow.data-dir", "./data"));
            boolean openBrowser = "true".equalsIgnoreCase(
                System.getProperty("docflow.open-browser", "false"));
            boolean restoreRestart = "restore".equalsIgnoreCase(
                System.getProperty("docflow.single-instance.mode", ""));

            SingleInstance.Decision d = restoreRestart
                ? SingleInstance.acquireForRestore(dataDir)
                : SingleInstance.acquireOrBrowse(dataDir, openBrowser);

            if (!d.shouldStart()) {
                if (d.runningPort() > 0) {
                    System.out.println("Docflow deja demarre sur http://127.0.0.1:"
                        + d.runningPort() + " - fenetre ouverte.");
                    System.out.flush();
                    System.out.println("[docflow] secondary exit via System.exit(0)");
                    System.out.flush();
                    // halt() instead of exit() so we don't get stuck in
                    // shutdown hooks / non-daemon threads: Desktop API
                    // or the AWT bootstrap could register an EDT that
                    // delays natural JVM shutdown past the test's
                    // WaitForExit window.
                    Runtime.getRuntime().halt(0);
                }
                // No healthy primary AND we could not acquire the lock
                // within the timeout. Refuse to start rather than risk a
                // second engine on the same data-dir (H2 lock contention,
                // numbering corruption).
                System.err.println("Docflow could not acquire the single-instance lock "
                    + "and no healthy engine was reachable within the timeout. Aborting.");
                System.err.flush();
                Runtime.getRuntime().halt(2);
            }
        }

        // We hold the lock → we are the primary. Now run the release-build
        // sanity check. Order matters: a secondary that would just open
        // the browser and exit doesn't need this check, and running it
        // earlier would print a confusing error message in the browser-
        // redirect path.
        refuseStartIfTestKeyEmbedded();

        if (System.getProperty("server.port") == null) {
            System.setProperty("server.port", pickPort());
        }
        // One-line "I am a primary and I am about to boot Spring" marker.
        // The single-instance harness (scripts/windows/install-cycle.ps1)
        // greps the engine.log for this exact prefix and asserts the
        // count equals 1 per primary launch — a secondary never prints
        // this line because it halt()s before reaching here.
        System.out.println("[docflow] engine started: instanceId="
            + EngineInstance.ID + " pid=" + EngineInstance.PID
            + " dataDir=" + System.getProperty("docflow.data-dir", "(unset)"));
        System.out.flush();

        var tSpring = StartupTimings.start("spring-boot");
        SpringApplication.run(EngineApplication.class, args);
        tSpring.done();
    }

    /** The Docflow.exe launcher delivers every command-line argument
     *  as-is into {@code argv}. Spring's own argument parser only runs
     *  inside {@link SpringApplication#run(Class, String...)}, which is
     *  far too late for the single-instance gate and the restart-mode
     *  signalling from {@code BackupService}. Promote the handful of
     *  properties we need pre-Spring. */
    private static void mirrorDocflowArgsToSystemProperties(String[] args) {
        for (String arg : args) {
            if (arg == null || !arg.startsWith("--")) continue;
            int eq = arg.indexOf('=');
            if (eq <= 2) continue;
            String key = arg.substring(2, eq);
            String val = arg.substring(eq + 1);
            if (!key.startsWith("docflow.")) continue;
            // Never clobber a -D on the JVM command line — it beats a
            // --docflow.* argument by Spring's own precedence rules.
            if (System.getProperty(key) == null) {
                System.setProperty(key, val);
            }
        }
    }

    /** Bundle root = the folder containing Docflow.exe (or docflow-engine.jar).
     *  Fills docflow.mappings-dir/data-dir/output-dir/log-dir/libreoffice.path
     *  from that root when not already set.
     *
     *  <p>Install-mode vs portable-mode: the Inno Setup installer drops the
     *  app under {@code %LOCALAPPDATA%\Programs\Docflow} and writes data into
     *  a <em>separate</em> location ({@code %LOCALAPPDATA%\Docflow}) so the
     *  program directory stays read-only and upgrades are safe. If a file
     *  called {@code portable.flag} sits next to the exe, we revert to
     *  portable semantics (data in the bundle root) — that's the shape the
     *  zip ships.</p> */
    private static void resolveBundlePaths() {
        Path root = bundleRoot();
        if (root == null) return;
        boolean portable = Files.exists(root.resolve("portable.flag"));
        Path dataRoot = portable ? root : installModeDataRoot(root);
        setIfUnset("docflow.mappings-dir", root.resolve("mappings").toAbsolutePath().toString());
        setIfUnset("docflow.data-dir",     dataRoot.resolve("data")   .toAbsolutePath().toString());
        setIfUnset("docflow.output-dir",   dataRoot.resolve("output") .toAbsolutePath().toString());
        setIfUnset("docflow.log-dir",      dataRoot.resolve("logs")   .toAbsolutePath().toString());
        setIfUnset("docflow.backups-dir",  dataRoot.resolve("backups").toAbsolutePath().toString());

        // Bundled LibreOffice: Windows → soffice.exe, Linux/macOS → soffice.
        Path lo = root.resolve("libreoffice");
        if (Files.exists(lo)) {
            Path win = lo.resolve("program").resolve("soffice.exe");
            Path nix = lo.resolve("program").resolve("soffice");
            if (Files.exists(win))      setIfUnset("docflow.libreoffice.path", win.toAbsolutePath().toString());
            else if (Files.exists(nix)) setIfUnset("docflow.libreoffice.path", nix.toAbsolutePath().toString());
        }
    }

    /** Install-mode data root: Windows → %LOCALAPPDATA%\Docflow, else bundle
     *  root (the zip has no concept of a per-user install location). */
    private static Path installModeDataRoot(Path root) {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.startsWith("windows")) {
            String local = System.getenv("LOCALAPPDATA");
            if (local != null && !local.isBlank()) return Path.of(local, "Docflow");
        }
        return root;
    }

    /** Best-effort: jpackage.app-path (set by Docflow.exe launcher) or the jar's parent. */
    private static Path bundleRoot() {
        String appPath = System.getProperty("jpackage.app-path");
        if (appPath != null && !appPath.isBlank()) {
            Path p = Path.of(appPath).getParent();
            if (p != null) return p;
        }
        try {
            Path self = Path.of(EngineApplication.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI());
            // Walk up until we find a dir that looks like the bundle (has `mappings`).
            Path dir = self.getParent();
            while (dir != null) {
                if (Files.isDirectory(dir.resolve("mappings"))) return dir;
                dir = dir.getParent();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static void setIfUnset(String key, String value) {
        if (System.getProperty(key) == null) System.setProperty(key, value);
    }

    /** Abort with exit code 86 if this is a release build whose embedded
     *  {@code /docflow.pub} matches the CI test key fingerprint baked into
     *  {@link BuildInfo#TEST_PUB_FINGERPRINT}. Prevents a stray test-signed
     *  binary from ever reaching a customer. No-op when either value is
     *  blank (dev build, or no test fingerprint declared). */
    static void refuseStartIfTestKeyEmbedded() {
        if (!BuildInfo.RELEASE_BUILD) return;
        if (BuildInfo.TEST_PUB_FINGERPRINT == null || BuildInfo.TEST_PUB_FINGERPRINT.isBlank()) return;
        String embedded = BuildInfo.embeddedLicencePubFingerprint();
        if (embedded == null) return;
        if (embedded.equalsIgnoreCase(BuildInfo.TEST_PUB_FINGERPRINT)) {
            System.err.println("REFUSING TO START: this release build has the CI TEST licence key embedded.");
            System.err.println("  embedded /docflow.pub fingerprint = " + embedded);
            System.err.println("  blocked test-key fingerprint     = " + BuildInfo.TEST_PUB_FINGERPRINT);
            System.err.println("Rebuild with the real production key (see docs/licence-keys.md).");
            System.exit(86);
        }
    }

    private static String pickPort() {
        int[] candidates = { 8080, 8081, 8082, 8083, 8090, 0 };
        for (int p : candidates) {
            try (ServerSocket s = new ServerSocket(p)) {
                return String.valueOf(s.getLocalPort());
            } catch (IOException ignored) {}
        }
        return "0";
    }

    @Bean
    PdfConverter pdfConverter(@Value("${docflow.libreoffice.path:}") String path) {
        return new PdfConverter(path.isBlank() ? null : path);
    }
}
