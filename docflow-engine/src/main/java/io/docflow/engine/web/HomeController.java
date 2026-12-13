package io.docflow.engine.web;

import io.docflow.api.doc.SourceDocument;
import io.docflow.api.render.PdfConverter;
import io.docflow.api.render.Renderer;
import io.docflow.engine.docs.DocumentService;
import io.docflow.engine.docs.DocumentStore;
import io.docflow.engine.load.LoadedMapping;
import io.docflow.engine.load.MappingLoader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.*;

/** Home + per-mapping form. No authentication; localhost-only. */
@Controller
public class HomeController {

    private final MappingLoader                            loader;
    private final Generator                                generator;
    private final DocumentService                          documents;
    private final io.docflow.engine.licence.LicenceService licenceService;
    private final Path                                     outputDir;

    public HomeController(MappingLoader loader, Generator generator,
                          DocumentService documents,
                          io.docflow.engine.licence.LicenceService licenceService,
                          @Value("${docflow.output-dir:./output}") String outputDir) throws IOException {
        this.loader = loader;
        this.generator = generator;
        this.documents = documents;
        this.licenceService = licenceService;
        this.outputDir = Path.of(outputDir);
        Files.createDirectories(this.outputDir);
    }

    @GetMapping("/")
    public String home(Model model) {
        model.addAttribute("mappings", loader.all());
        model.addAttribute("licence",  licenceService.state());
        return "home";
    }

    @GetMapping("/ui/history")
    public String historyPage(Model model) {
        model.addAttribute("mappings", loader.all());
        model.addAttribute("licence",  licenceService.state());
        return "history";
    }

    @GetMapping("/ui/a-propos")
    public String aboutPage(Model model,
            io.docflow.engine.modules.ModuleInstallService modules) {
        model.addAttribute("mappings",    loader.all());
        model.addAttribute("licence",     licenceService.state());
        model.addAttribute("licenceId",   licenceService.licenceId());
        model.addAttribute("engineVersion",  io.docflow.engine.BuildInfo.BUILD_VERSION);
        model.addAttribute("buildTimestamp", io.docflow.engine.BuildInfo.BUILD_TIMESTAMP);
        model.addAttribute("buildCommit",    io.docflow.engine.BuildInfo.BUILD_COMMIT);
        model.addAttribute("pendingValidation", modules.pendingValidation());
        return "about";
    }

    @GetMapping("/mapping/{id}")
    public String mappingForm(@PathVariable String id, Model model) {
        LoadedMapping lm = loader.byId(id).orElseThrow(() ->
            new ResponseStatusException("No mapping with id " + id, HttpStatus.NOT_FOUND));
        Class<?> targetClass = inferTargetClass(lm);
        model.addAttribute("mapping", lm);
        model.addAttribute("fields", FieldMeta.of(targetClass));
        model.addAttribute("roles",  lm.mapping().sources()); // one drop zone per role
        model.addAttribute("licence", licenceService.state());
        return "mapping";
    }

    /**
     * Live recompute — never consumes a sequence number, never returns 500.
     * Body: legacy {@code {aBase64, filename, inputs}} OR multi-source
     * {@code {sources: {role: {base64, filename}}, inputs}}.
     */
    @PostMapping("/mapping/{id}/preview")
    @ResponseBody
    public Map<String, Object> preview(@PathVariable String id,
                                       @RequestBody Map<String, Object> body) {
        LoadedMapping lm = loader.byId(id).orElse(null);
        if (lm == null) return Map.of(
            "error", "Transformation inconnue : " + id,
            "target", Map.of(), "checks", List.of(), "fieldErrors", Map.of());
        try {
            io.docflow.api.Sources sources = buildSources(body);
            Map<String, String> fieldErrors = lm.mapping().fieldErrors(sources);
            Generator.Output out = generator.preview(lm, sources, inputsOf(body));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("numero_provisoire", out.sequenceDisplay());
            result.put("target", out.target());
            result.put("checks", out.checks());
            result.put("fieldErrors", fieldErrors);
            return result;
        } catch (Exception e) {
            return Map.of(
                "error",             "Erreur serveur : " + e.getMessage(),
                "target",            Map.of(),
                "checks",            List.of(),
                "fieldErrors",       Map.of(),
                "numero_provisoire", ""
            );
        }
    }

    /** Save a BROUILLON. No sequence consumed; the drafts live under
     *  {@code output/<mapping>/drafts/<uuid>.docx|.pdf}, watermarked. */
    @PostMapping("/mapping/{id}/render")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> render(@PathVariable String id,
                                                      @RequestBody Map<String, Object> body) {
        LoadedMapping lm = loader.byId(id).orElse(null);
        if (lm == null)
            return ResponseEntity.badRequest().body(Map.of("error", "Transformation inconnue : " + id));
        try {
            io.docflow.api.Sources sources = buildSources(body);
            Map<String, DocumentService.RawSource> raw = buildRawSources(body);
            DocumentService.DraftResult dr = documents.saveDraft(
                lm, sources, inputsOf(body), raw);
            if (!dr.ok()) {
                return ResponseEntity.badRequest().body(Map.of(
                    "error",  dr.error(),
                    "checks", dr.checks(),
                    "target", dr.target()
                ));
            }
            Map<String, Object> ok = new LinkedHashMap<>();
            ok.put("ok",        true);
            ok.put("id",        dr.document().id());
            ok.put("status",    "BROUILLON");
            ok.put("numero",    "");                              // not allocated yet
            ok.put("timestamp", Instant.now().toString());
            ok.put("docxUrl",   "/api/v1/documents/" + dr.document().id() + "/docx");
            ok.put("pdfUrl",    dr.hasPdf() ? "/api/v1/documents/" + dr.document().id() + "/pdf" : "");
            ok.put("checks",    dr.checks());
            ok.put("target",    dr.target());
            return ResponseEntity.ok(ok);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error",
                "Erreur serveur : " + e.getMessage()));
        }
    }

    /** Per-mapping history: proxies to /api/v1/history?mapping=<id>. Kept
     *  for backward compat with the per-mapping UI. */
    @GetMapping("/mapping/{id}/history")
    @ResponseBody
    public List<Map<String, Object>> history(@PathVariable String id) {
        return documents.store().search(
            new DocumentStore.Filter(id, null, null, null, null))
            .stream()
            .map(DocumentsController::docJson)
            .toList();
    }

    private static long readTime(Path p) {
        try { return Files.getLastModifiedTime(p).toMillis(); } catch (IOException e) { return 0; }
    }

    @GetMapping("/mapping/{id}/download")
    public ResponseEntity<byte[]> download(@PathVariable String id, @RequestParam String file) throws IOException {
        Path f = outputDir.resolve(id).resolve(file);
        if (!Files.exists(f)) return ResponseEntity.notFound().build();
        MediaType ct = file.endsWith(".pdf") ? MediaType.APPLICATION_PDF : MediaType.APPLICATION_OCTET_STREAM;
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + file)
            .contentType(ct)
            .body(Files.readAllBytes(f));
    }

    @PostMapping("/api/v1/reload")
    @ResponseBody
    public Map<String, Object> reload() {
        loader.reload();
        return Map.of("mappings", loader.all().stream()
            .map(lm -> Map.of("id", lm.id(), "name", lm.mapping().name())).toList());
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private SourceDocument readSource(Map<String, Object> body) throws Exception {
        String aBase64 = (String) body.get("aBase64");
        byte[] aBytes  = aBase64 != null ? Base64.getDecoder().decode(aBase64) : new byte[0];
        String filename = String.valueOf(body.getOrDefault("filename", "a.docx"));
        return generator.read(aBytes, filename);
    }

    /** Hard limit on every uploaded source document. Keep this low — drafts
     *  store the full base64 in the H2 CLOB column, so a bloated upload
     *  balloons both the DB and later re-renders. */
    private static final int MAX_SOURCE_BYTES = 5 * 1024 * 1024; // 5 MiB

    /** Turn the request body into a typed {@link io.docflow.api.Sources}.
     *  Accepts both the legacy single-source shape and the new multi-source
     *  one. Throws {@link IllegalArgumentException} with a French message
     *  when any slot exceeds the 5 MiB limit. */
    @SuppressWarnings("unchecked")
    private io.docflow.api.Sources buildSources(Map<String, Object> body) throws Exception {
        Map<String, SourceDocument> parsed = new LinkedHashMap<>();
        Object sources = body.get("sources");
        if (sources instanceof Map<?, ?> m) {
            for (var entry : ((Map<String, Map<String, String>>) m).entrySet()) {
                String role = entry.getKey();
                Map<String, String> raw = entry.getValue();
                if (raw == null) continue;
                String b64 = raw.get("base64");
                if (b64 == null || b64.isBlank()) continue;
                byte[] bytes = Base64.getDecoder().decode(b64);
                if (bytes.length > MAX_SOURCE_BYTES) {
                    throw new IllegalArgumentException(
                        "Le fichier \"" + role + "\" dépasse la taille maximale de 5 Mo ("
                        + (bytes.length / 1024 / 1024) + " Mo).");
                }
                String fname = raw.getOrDefault("filename", role + ".docx");
                parsed.put(role, generator.read(bytes, fname));
            }
        }
        if (parsed.isEmpty()) {
            // Legacy single-source body
            String b64 = (String) body.get("aBase64");
            byte[] bytes = b64 != null ? Base64.getDecoder().decode(b64) : new byte[0];
            if (bytes.length > MAX_SOURCE_BYTES) {
                throw new IllegalArgumentException(
                    "Le fichier source dépasse la taille maximale de 5 Mo ("
                    + (bytes.length / 1024 / 1024) + " Mo).");
            }
            parsed.put("source", readSource(body));
        }
        return new io.docflow.api.Sources(parsed);
    }

    @SuppressWarnings("unchecked")
    private Map<String, DocumentService.RawSource> buildRawSources(Map<String, Object> body) {
        Map<String, DocumentService.RawSource> out = new LinkedHashMap<>();
        Object sources = body.get("sources");
        if (sources instanceof Map<?, ?> m) {
            for (var entry : ((Map<String, Map<String, String>>) m).entrySet()) {
                Map<String, String> raw = entry.getValue();
                if (raw == null || raw.get("base64") == null) continue;
                out.put(entry.getKey(), new DocumentService.RawSource(
                    raw.get("base64"), raw.getOrDefault("filename", entry.getKey() + ".docx")));
            }
        }
        if (out.isEmpty()) {
            String b64 = (String) body.get("aBase64");
            if (b64 != null && !b64.isBlank()) {
                out.put("source", new DocumentService.RawSource(
                    b64, String.valueOf(body.getOrDefault("filename", "a.docx"))));
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> inputsOf(Map<String, Object> body) {
        Object v = body.get("inputs");
        return v instanceof Map ? (Map<String, String>) v : Map.of();
    }

    private Class<?> inferTargetClass(LoadedMapping lm) {
        for (var t : lm.mapping().getClass().getGenericInterfaces()) {
            if (t instanceof java.lang.reflect.ParameterizedType pt
                    && pt.getRawType() == io.docflow.api.Mapping.class) {
                var args = pt.getActualTypeArguments();
                if (args.length == 2 && args[1] instanceof Class<?> c) return c;
            }
        }
        return Object.class;
    }

    static class ResponseStatusException extends RuntimeException {
        final HttpStatus status;
        ResponseStatusException(String msg, HttpStatus s) { super(msg); this.status = s; }
    }
}
