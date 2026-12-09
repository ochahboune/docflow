package io.docflow.app.gen.pkg;

import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.pkg.DfpkgReader;
import io.docflow.core.gen.pkg.PackageVerificationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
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
     * @return the assigned package id
     */
    public String importPackage(byte[] dfpkgBytes) throws Exception {
        DfpkgContents contents = DfpkgReader.read(dfpkgBytes, signingService.publicKey());

        List<String> failures = DfpkgReader.verifyExamples(contents);
        if (!failures.isEmpty()) {
            throw new PackageVerificationException(
                "Les exemples ont échoué au rejeu : " + String.join(", ", failures));
        }

        String id = UUID.randomUUID().toString();
        Files.write(storeDir.resolve(id + ".dfpkg"), dfpkgBytes);
        return id;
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
