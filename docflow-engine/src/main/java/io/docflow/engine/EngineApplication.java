package io.docflow.engine;

import io.docflow.api.render.PdfConverter;
import io.docflow.engine.cli.Cli;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;

@SpringBootApplication
public class EngineApplication {

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && Cli.isCliInvocation(args[0])) {
            System.exit(Cli.run(args));
        }

        // Resolve relative paths against the jar's bundle directory so Docflow.exe
        // works from any folder the user double-clicks it in (including paths with
        // spaces and accents). When launched from a jpackage app-image,
        // {@code jpackage.app-path} points at the launcher.
        resolveBundlePaths();

        if (System.getProperty("server.port") == null) {
            System.setProperty("server.port", pickPort());
        }
        SpringApplication.run(EngineApplication.class, args);
    }

    /** Bundle root = the folder containing Docflow.exe (or docflow-engine.jar).
     *  Fills docflow.mappings-dir/data-dir/output-dir/log-dir/libreoffice.path
     *  from that root when not already set. */
    private static void resolveBundlePaths() {
        Path root = bundleRoot();
        if (root == null) return;
        setIfUnset("docflow.mappings-dir", root.resolve("mappings").toAbsolutePath().toString());
        setIfUnset("docflow.data-dir",     root.resolve("data")    .toAbsolutePath().toString());
        setIfUnset("docflow.output-dir",   root.resolve("output")  .toAbsolutePath().toString());
        setIfUnset("docflow.log-dir",      root.resolve("logs")    .toAbsolutePath().toString());

        // Bundled LibreOffice: Windows → soffice.exe, Linux/macOS → soffice.
        Path lo = root.resolve("libreoffice");
        if (Files.exists(lo)) {
            Path win = lo.resolve("program").resolve("soffice.exe");
            Path nix = lo.resolve("program").resolve("soffice");
            if (Files.exists(win))      setIfUnset("docflow.libreoffice.path", win.toAbsolutePath().toString());
            else if (Files.exists(nix)) setIfUnset("docflow.libreoffice.path", nix.toAbsolutePath().toString());
        }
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
