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

        // Fail-closed startup gate: a release build must not ship the CI
        // test key by accident. BuildInfo.TEST_PUB_FINGERPRINT is set at
        // release-time from a secret; if /docflow.pub matches, abort.
        refuseStartIfTestKeyEmbedded();

        // Resolve relative paths against the jar's bundle directory so Docflow.exe
        // works from any folder the user double-clicks it in (including paths with
        // spaces and accents). When launched from a jpackage app-image,
        // {@code jpackage.app-path} points at the launcher.
        resolveBundlePaths();

        // Single-instance: if another engine already serves this data-dir,
        // open the browser on it and exit. Opt out with --docflow.single-instance=false
        // (tests do this because the data-dir is per-test and the lock is cheap).
        boolean singleInstance = !"false".equalsIgnoreCase(
            System.getProperty("docflow.single-instance", "true"));
        if (singleInstance) {
            Path dataDir = Path.of(System.getProperty("docflow.data-dir", "./data"));
            SingleInstance.Decision d = SingleInstance.acquireOrBrowse(dataDir,
                "true".equalsIgnoreCase(System.getProperty("docflow.open-browser", "false")));
            if (!d.shouldStart()) {
                System.out.println("Docflow déjà démarré sur http://localhost:"
                    + d.runningPort() + " — fenêtre ouverte.");
                System.exit(0);
            }
        }

        if (System.getProperty("server.port") == null) {
            System.setProperty("server.port", pickPort());
        }
        SpringApplication.run(EngineApplication.class, args);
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
