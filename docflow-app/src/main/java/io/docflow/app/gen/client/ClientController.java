package io.docflow.app.gen.client;

import io.docflow.app.gen.pkg.ImportedPackageInfo;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.pkg.PackageVerificationException;
import io.docflow.core.gen.model.TransformLogic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/client")
public class ClientController {

    private static final Logger log = LoggerFactory.getLogger(ClientController.class);

    private final PackageStore packageStore;
    private final ClientRunService runService;

    public ClientController(PackageStore packageStore, ClientRunService runService) {
        this.packageStore = packageStore;
        this.runService = runService;
    }

    // ---- model list --------------------------------------------------------

    @GetMapping
    public String main(Model model) throws Exception {
        model.addAttribute("packages", packageStore.listPackages());
        return "client/main";
    }

    @PostMapping("/import")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> importPackage(
            @RequestParam("file") MultipartFile file) {
        String origin = file.getOriginalFilename() != null ? file.getOriginalFilename() : "(unnamed)";
        long size = file.getSize();
        try {
            String id = packageStore.importPackage(file.getBytes());
            List<ImportedPackageInfo> packages = packageStore.listPackages();
            log.info("Import OK: file={} size={}B id={}", origin, size, id);
            return ResponseEntity.ok(Map.of("id", id, "packages", packages));
        } catch (PackageVerificationException e) {
            // Signature / manifest / replay failure — the exact cause matters for operators.
            log.warn("Import rejected (PackageVerificationException): file={} size={}B cause=\"{}\"",
                origin, size, e.getMessage(), e);
            return ResponseEntity.badRequest().body(Map.of("error",
                "Paquet modifié ou corrompu. Demandez un nouveau paquet."));
        } catch (Exception e) {
            log.error("Import failed (unexpected): file={} size={}B", origin, size, e);
            return ResponseEntity.badRequest().body(Map.of("error",
                "Paquet modifié ou corrompu. Demandez un nouveau paquet."));
        }
    }

    @GetMapping("/models")
    @ResponseBody
    public List<ImportedPackageInfo> listModels() throws Exception {
        return packageStore.listPackages();
    }

    // ---- run screen --------------------------------------------------------

    @GetMapping("/run/{id}")
    public String runScreen(@PathVariable String id, Model model) throws Exception {
        DfpkgContents contents = packageStore.loadPackage(id);
        TransformLogic logic = TransformLogic.parse(contents.logicYaml());
        model.addAttribute("packageId",   id);
        model.addAttribute("packageName", logic.getName() != null ? logic.getName() : id);
        model.addAttribute("fields",      runService.prepareFields(id));
        model.addAttribute("history",     runService.getHistory(id));
        model.addAttribute("latestSeq",   runService.latestSequence(id));
        return "client/run";
    }

    @PostMapping("/run/{id}/extract")
    @ResponseBody
    public ResponseEntity<Map<String, String>> extract(
            @PathVariable String id,
            @RequestParam("file") MultipartFile file) {
        try {
            String filename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "doc.docx";
            int dot = filename.lastIndexOf('.');
            String ext = dot >= 0 ? filename.substring(dot + 1) : "docx";
            Map<String, String> values = runService.extract(id, file.getBytes(), ext);
            return ResponseEntity.ok(values);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/run/{id}/generate")
    @ResponseBody
    public ResponseEntity<ClientRunResult> generate(
            @PathVariable String id,
            @RequestBody Map<String, String> fieldInputs) {
        try {
            ClientRunResult result = runService.generate(id, fieldInputs);
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(
                new ClientRunResult(0, Map.of(), List.of(Map.of("field", "_engine", "message", e.getMessage())), false, false, false, List.of(), Map.of()));
        }
    }

    @GetMapping("/run/{id}/download/docx")
    public ResponseEntity<byte[]> downloadDocx(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int seq) {
        try {
            int s = seq > 0 ? seq : runService.latestSequence(id);
            byte[] bytes = runService.downloadDocx(id, s);
            if (bytes == null) return ResponseEntity.notFound().build();
            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=document-" + String.format("%04d", s) + ".docx")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(bytes);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @PostMapping("/run/{id}/download/docx")
    public ResponseEntity<byte[]> downloadDocxPost(
            @PathVariable String id,
            @RequestBody Map<String, String> fieldInputs) {
        try {
            RenderResult rr = runService.renderAndAllocate(id, fieldInputs);
            byte[] bytes = rr.docxBytes();
            if (bytes == null) return ResponseEntity.notFound().build();
            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=document.docx")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(bytes);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @PostMapping("/run/{id}/download/pdf")
    public ResponseEntity<byte[]> downloadPdfPost(
            @PathVariable String id,
            @RequestBody Map<String, String> fieldInputs) {
        try {
            RenderResult rr = runService.renderAndAllocate(id, fieldInputs);
            byte[] docx = rr.docxBytes();
            if (docx == null) return ResponseEntity.status(503)
                .body("PDF non disponible (pas de template).".getBytes());
            byte[] pdf = io.docflow.core.gen.render.GenPdfConverter.convert(docx);
            if (pdf == null) return ResponseEntity.status(503)
                .body("PDF non disponible (LibreOffice non installé).".getBytes());
            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=document.pdf")
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdf);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/run/{id}/download/pdf")
    public ResponseEntity<byte[]> downloadPdf(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int seq) {
        try {
            int s = seq > 0 ? seq : runService.latestSequence(id);
            byte[] bytes = runService.downloadPdf(id, s);
            if (bytes == null) return ResponseEntity.status(503)
                .body("PDF non disponible (LibreOffice non installé).".getBytes());
            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=document-" + String.format("%04d", s) + ".pdf")
                .contentType(MediaType.APPLICATION_PDF)
                .body(bytes);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/run/{id}/history")
    @ResponseBody
    public List<RunSummary> history(@PathVariable String id) {
        return runService.getHistory(id);
    }

    @DeleteMapping("/models/{id}")
    @ResponseBody
    public ResponseEntity<String> deleteModel(@PathVariable String id) {
        try {
            packageStore.deletePackage(id);
            return ResponseEntity.ok("Paquet supprimé.");
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body("Erreur suppression : " + e.getMessage());
        }
    }
}
