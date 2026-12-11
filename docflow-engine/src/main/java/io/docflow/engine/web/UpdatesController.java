package io.docflow.engine.web;

import io.docflow.engine.modules.UpdateCheckService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/updates")
public class UpdatesController {

    private final UpdateCheckService svc;

    public UpdatesController(UpdateCheckService svc) { this.svc = svc; }

    @GetMapping("/status")
    public Map<String, Object> status() {
        UpdateCheckService.Result r = svc.lastResult();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled",        r.enabled());
        m.put("checkedAt",      r.checkedAt() == null ? null : r.checkedAt().toString());
        m.put("hasUpdate",      r.hasUpdate());
        m.put("frozen",         r.frozen());
        m.put("engine",         r.engine());
        m.put("modules",        r.modules());
        m.put("signatureValid", r.signatureValid());
        m.put("releaseNotesFr", r.releaseNotesFr());
        m.put("error",          r.error());
        return m;
    }

    @PostMapping("/opt-in")  public ResponseEntity<Map<String, Object>> optIn()  throws Exception {
        svc.optIn();  return ResponseEntity.ok(Map.of("enabled", true));
    }
    @PostMapping("/opt-out") public ResponseEntity<Map<String, Object>> optOut() throws Exception {
        svc.optOut(); return ResponseEntity.ok(Map.of("enabled", false));
    }
    @PostMapping("/check")
    public ResponseEntity<Map<String, Object>> check() {
        try { return ResponseEntity.ok(statusOf(svc.fetchNow())); }
        catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error",
                "Erreur réseau : " + e.getMessage()));
        }
    }
    private static Map<String, Object> statusOf(UpdateCheckService.Result r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hasUpdate",      r.hasUpdate());
        m.put("frozen",         r.frozen());
        m.put("engine",         r.engine());
        m.put("modules",        r.modules());
        m.put("signatureValid", r.signatureValid());
        m.put("releaseNotesFr", r.releaseNotesFr());
        return m;
    }
}
