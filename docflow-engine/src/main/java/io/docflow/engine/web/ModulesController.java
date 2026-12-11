package io.docflow.engine.web;

import io.docflow.engine.modules.ModuleInstallService;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;

/** Install / preview / rollback endpoints for {@code .dfmod} packages. */
@RestController
@RequestMapping("/api/v1/modules")
public class ModulesController {

    private final ModuleInstallService service;

    public ModulesController(ModuleInstallService service) { this.service = service; }

    /** Preview: parse + verify + run the gates, return a payload the À propos
     *  UI renders for confirmation. No file-system mutation. */
    @PostMapping(value = "/preview", consumes = { MediaType.MULTIPART_FORM_DATA_VALUE })
    public ResponseEntity<Map<String, Object>> preview(@RequestParam("file") MultipartFile file) {
        try {
            ModuleInstallService.Preview p = service.preview(file.getBytes());
            return ResponseEntity.ok(previewJson(p));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error",
                "Erreur serveur : " + e.getMessage()));
        }
    }

    @PostMapping(value = "/install", consumes = { MediaType.MULTIPART_FORM_DATA_VALUE })
    public ResponseEntity<Map<String, Object>> install(@RequestParam("file") MultipartFile file) {
        try {
            ModuleInstallService.Installed r = service.install(file.getBytes());
            return ResponseEntity.ok(Map.of(
                "id",              r.id(),
                "version",         r.version(),
                "previousVersion", r.previousVersion() == null ? "" : r.previousVersion(),
                "installedAt",     r.at().toString()
            ));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error",
                "Erreur serveur : " + e.getMessage()));
        }
    }

    @PostMapping("/{id}/rollback")
    public ResponseEntity<Map<String, Object>> rollback(@PathVariable String id) {
        try {
            ModuleInstallService.Installed r = service.rollback(id);
            return ResponseEntity.ok(Map.of(
                "id",              r.id(),
                "version",         r.version(),
                "previousVersion", r.previousVersion() == null ? "" : r.previousVersion()
            ));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error",
                "Erreur serveur : " + e.getMessage()));
        }
    }

    /** Clears the "en attente de validation" flag set when the operator
     *  installed a major-version bump. Documents issued after this call
     *  stop being forced into draft. */
    @PostMapping("/{id}/validate")
    public ResponseEntity<Map<String, Object>> validate(@PathVariable String id) {
        try {
            boolean cleared = service.validate(id);
            return ResponseEntity.ok(Map.of("id", id, "wasPending", cleared));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error",
                "Erreur serveur : " + e.getMessage()));
        }
    }

    private static Map<String, Object> previewJson(ModuleInstallService.Preview p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id",              p.id());
        m.put("fromVersion",     p.fromVersion());
        m.put("toVersion",       p.toVersion());
        m.put("minEngineVersion",p.minEngineVersion());
        m.put("engineVersion",   p.engineVersion());
        m.put("client",          p.client());
        m.put("licenceClient",   p.licenceClient());
        m.put("allowedMappings", p.allowedMappings());
        m.put("releaseNotesFr",  p.releaseNotesFr());
        m.put("canInstall",      p.canInstall());
        m.put("blockingReason",  p.blockingReason());
        return m;
    }
}
