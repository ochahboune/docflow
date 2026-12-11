package io.docflow.engine.web;

import io.docflow.engine.backup.BackupService;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Backup endpoints + a read-only gate that the issue/cancel paths respect
 *  during an in-flight restore. */
@RestController
@RequestMapping("/api/v1/backup")
public class BackupController {

    private final BackupService service;

    public BackupController(BackupService service) { this.service = service; }

    @GetMapping
    public List<Map<String, Object>> list() throws Exception {
        return service.list();
    }

    @PostMapping("/now")
    public ResponseEntity<Map<String, Object>> backupNow() {
        try {
            BackupService.Result r = service.takeBackup("manual");
            return ResponseEntity.ok(Map.of(
                "file",  java.nio.file.Path.of(r.file()).getFileName().toString(),
                "bytes", r.bytes()
            ));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error",
                "Sauvegarde refusée : " + e.getMessage()));
        }
    }

    @PostMapping("/restore")
    public ResponseEntity<Map<String, Object>> restore(@RequestParam String name) {
        try {
            service.restore(name);
            return ResponseEntity.ok(Map.of(
                "status", "ok",
                "message", "Restauration en cours — Docflow redémarre."
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error",
                "Restauration échouée : " + e.getMessage()));
        }
    }
}
