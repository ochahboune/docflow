package io.docflow.engine.web;

import io.docflow.api.render.PdfConverter;
import io.docflow.engine.licence.LicenceService;
import io.docflow.engine.load.LoadedMapping;
import io.docflow.engine.load.MappingLoader;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class HealthController {

    private final MappingLoader   loader;
    private final PdfConverter    pdf;
    private final LicenceService  licence;

    public HealthController(MappingLoader loader, PdfConverter pdf, LicenceService licence) {
        this.loader = loader;
        this.pdf = pdf;
        this.licence = licence;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "UP");
        // Version/timestamp/commit are compile-time literals baked into
        // BuildInfo by templating-maven-plugin. The hard-coded "1.0.0"
        // that used to live here was wrong for every non-matching
        // snapshot or release — pulling from the constants keeps /health
        // honest about what the shipped jar actually is.
        m.put("version", io.docflow.engine.BuildInfo.BUILD_VERSION);
        m.put("buildTimestamp", io.docflow.engine.BuildInfo.BUILD_TIMESTAMP);
        m.put("commit", io.docflow.engine.BuildInfo.BUILD_COMMIT);
        // Per-JVM identity: the single-instance harness asserts on
        // these to prove that only one engine is running on this
        // data-dir across launches. engineInstanceId is a fresh UUID
        // per JVM; pid is the OS process id (matches
        // Get-NetTCPConnection -LocalPort 8080 -State Listen).
        m.put("engineInstanceId", io.docflow.engine.EngineInstance.ID);
        m.put("pid", io.docflow.engine.EngineInstance.PID);
        // Machine fingerprint. Stable across JVM launches on the same
        // host (same registry MachineGuid / /etc/machine-id value) so
        // the install-cycle harness can assert equality across two
        // launches. Falls back to the UNKNOWN sentinel if the OS
        // source isn't readable — see MachineFingerprint.
        m.put("machineFingerprint", io.docflow.engine.licence.MachineFingerprint.compute());
        // Three-valued pdf state so the harness + UI can distinguish
        // "not configured" from "configured but not yet warmed up".
        // For callers that still parse a boolean, true == AVAILABLE,
        // false == UNAVAILABLE, "warming" is a transient string during
        // the very first PDF request.
        m.put("pdf", switch (pdf.state()) {
            case AVAILABLE -> true;
            case UNAVAILABLE -> false;
            case WARMING -> "warming";
        });
        // ── Runtime inventory — pointed at every operator diagnostic so a
        // support engineer can cross-check a client's exposure against our
        // vuln database without touching the box.
        Map<String, Object> runtime = new LinkedHashMap<>();
        runtime.put("java",         System.getProperty("java.version"));
        runtime.put("jreVendor",    System.getProperty("java.vendor"));
        runtime.put("os",           System.getProperty("os.name") + " "
                                  + System.getProperty("os.version"));
        runtime.put("libreoffice",  io.docflow.engine.web.RuntimeInfo.libreOfficeVersion());
        runtime.put("sbomDate",     io.docflow.engine.web.RuntimeInfo.sbomDate());
        m.put("runtime", runtime);
        List<Map<String, String>> mappings = loader.all().stream()
            .map(lm -> Map.of("id", lm.id(), "name", lm.mapping().name(), "jar", lm.jarName()))
            .toList();
        m.put("mappings", mappings);

        LicenceService.State s = licence.state();
        Map<String, Object> lic = new LinkedHashMap<>();
        lic.put("status",    s.status().name());
        lic.put("readOnly",  s.isReadOnly());
        lic.put("daysLeft",  s.daysUntilExpiry());
        lic.put("warning",   s.bannerMessage());
        lic.put("client",    s.licence() == null ? null : s.licence().client());
        lic.put("expiresAt", s.licence() == null ? null : s.licence().expiresAt().toString());
        lic.put("allowed",   s.licence() == null ? null : s.licence().allowedMappings());
        // Licence id — derived from a short SHA-256 of the signed envelope,
        // so support can quote one short string that matches what the
        // operator sees in À propos and what the registry knows about.
        lic.put("id",        licence.licenceId());
        m.put("licence",     lic);

        m.put("timestamp", Instant.now().toString());
        return m;
    }
}
