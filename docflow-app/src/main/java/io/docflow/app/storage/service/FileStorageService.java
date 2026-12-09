package io.docflow.app.storage.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

@Service
public class FileStorageService {

    private final Path storageDir;

    public FileStorageService(@Value("${docflow.storage.dir:./storage}") String dir) {
        this.storageDir = Path.of(dir);
    }

    public void store(String fileHash, byte[] bytes) {
        try {
            Files.createDirectories(storageDir);
            Files.write(storageDir.resolve(fileHash + ".bin"), bytes);
        } catch (IOException ignored) {
            // Best-effort: failure to store does not block the upload
        }
    }

    public Optional<byte[]> load(String fileHash) {
        if (fileHash == null || fileHash.isBlank()) return Optional.empty();
        Path p = storageDir.resolve(fileHash + ".bin");
        try {
            if (Files.exists(p)) return Optional.of(Files.readAllBytes(p));
        } catch (IOException ignored) {}
        return Optional.empty();
    }
}
