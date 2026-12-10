package io.docflow.engine;

import io.docflow.api.render.PdfConverter;
import io.docflow.engine.cli.Cli;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
import java.net.ServerSocket;

@SpringBootApplication
public class EngineApplication {

    public static void main(String[] args) throws Exception {
        // CLI subcommands bypass Spring Boot entirely.
        if (args.length > 0 && Cli.isCliInvocation(args[0])) {
            System.exit(Cli.run(args));
        }

        // Web mode: auto-pick port starting at 8080 unless -Dserver.port is set.
        // Bind address is driven by application*.properties: default is
        // 127.0.0.1 (portable Windows zip); the `dev` profile switches to
        // 0.0.0.0 (useful from WSL where Windows localhost forwarding can
        // trip on IPv6-mapped IPv4, from a LAN, from Docker, etc.).
        if (System.getProperty("server.port") == null) {
            System.setProperty("server.port", pickPort());
        }
        SpringApplication.run(EngineApplication.class, args);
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
