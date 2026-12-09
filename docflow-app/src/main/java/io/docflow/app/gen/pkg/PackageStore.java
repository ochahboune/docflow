package io.docflow.app.gen.pkg;

import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.pkg.DfpkgReader;
import io.docflow.core.gen.pkg.PackageVerificationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Stream;

@Service
public class PackageStore {

    private final Path storeDir;
    private final SigningService signingService;

    public PackageStore(
            @Value("${docflow.data-dir:./docflow-data}") String dataDir,
            SigningService signingService) throws Exception {
        this.signingService = signingService;
        this.storeDir = Path.of(dataDir, "client", "imported");
        Files.createDirectories(storeDir);
    }

    /**
     * Imports a .dfpkg file: verifies signature, replays all examples, stores if everything passes.
     * Deduplicates by SHA-256: if same bytes already imported, returns existing id.
     * @return the assigned package id
     */
    public String importPackage(byte[] dfpkgBytes) throws Exception {
        DfpkgContents contents = DfpkgReader.read(dfpkgBytes, signingService.publicKey());

        List<String> failures = DfpkgReader.verifyExamples(contents);
        if (!failures.isEmpty()) {
            throw new PackageVerificationException(
                "Les exemples ont échoué au rejeu : " + String.join(", ", failures));
        }

        // Deduplication: check if same bytes already stored
        String hexHash = sha256hex(dfpkgBytes);
        try (Stream<Path> s = Files.list(storeDir)) {
            Optional<Path> existing = s
                .filter(p -> p.toString().endsWith(".sha256"))
                .filter(p -> {
                    try { return hexHash.equals(Files.readString(p).trim()); }
                    catch (Exception ignored) { return false; }
                })
                .findFirst();
            if (existing.isPresent()) {
                // Return existing id
                String existingId = existing.get().getFileName().toString().replace(".sha256", "");
                if (Files.exists(storeDir.resolve(existingId + ".dfpkg"))) return existingId;
            }
        }

        String id = UUID.randomUUID().toString();
        Files.write(storeDir.resolve(id + ".dfpkg"), dfpkgBytes);
        Files.writeString(storeDir.resolve(id + ".sha256"), hexHash);
        return id;
    }

    public void deletePackage(String id) throws java.io.IOException {
        Files.deleteIfExists(storeDir.resolve(id + ".dfpkg"));
        Files.deleteIfExists(storeDir.resolve(id + ".sha256"));
    }

    private static String sha256hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] hash = md.digest(data);
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    public List<ImportedPackageInfo> listPackages() throws Exception {
        if (!Files.exists(storeDir)) return List.of();
        List<ImportedPackageInfo> result = new ArrayList<>();
        try (Stream<Path> stream = Files.list(storeDir)) {
            List<Path> files = stream
                .filter(p -> p.toString().endsWith(".dfpkg"))
                .sorted()
                .toList();
            for (Path p : files) {
                try {
                    byte[] bytes = Files.readAllBytes(p);
                    DfpkgContents c = DfpkgReader.read(bytes, null);
                    String id = p.getFileName().toString().replace(".dfpkg", "");
                    // Extract name from logic.yaml "name:" field (first occurrence)
                    String name = extractName(c.logicYaml());
                    result.add(new ImportedPackageInfo(id, name, c.examples().size()));
                } catch (Exception ignored) {}
            }
        }
        return result;
    }

    public DfpkgContents loadPackage(String id) throws Exception {
        Path path = storeDir.resolve(id + ".dfpkg");
        if (!Files.exists(path)) throw new NoSuchElementException("Paquet introuvable : " + id);
        return DfpkgReader.read(Files.readAllBytes(path), signingService.publicKey());
    }

    private static String extractName(String logicYaml) {
        for (String line : logicYaml.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("name:")) {
                return trimmed.substring(5).trim().replace("\"", "").replace("'", "");
            }
        }
        return "Sans nom";
    }
}
