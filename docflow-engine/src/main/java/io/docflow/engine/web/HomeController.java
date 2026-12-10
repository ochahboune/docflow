package io.docflow.engine.web;

import io.docflow.api.doc.SourceDocument;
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
import java.time.Instant;
import java.util.*;

/** Home + per-mapping form. No authentication; localhost-only. */
@Controller
public class HomeController {

    private final MappingLoader loader;
    private final Generator     generator;
    private final Path          outputDir;

    public HomeController(MappingLoader loader, Generator generator,
                          @Value("${docflow.output-dir:./output}") String outputDir) throws IOException {
        this.loader = loader;
        this.generator = generator;
        this.outputDir = Path.of(outputDir);
        Files.createDirectories(this.outputDir);
    }

    @GetMapping("/")
    public String home(Model model) {
        model.addAttribute("mappings", loader.all());
        return "home";
    }

    @GetMapping("/mapping/{id}")
    public String mappingForm(@PathVariable String id, Model model) {
        LoadedMapping lm = loader.byId(id).orElseThrow(() ->
            new ResponseStatusException("No mapping with id " + id, HttpStatus.NOT_FOUND));
        Class<?> targetClass = inferTargetClass(lm);
        model.addAttribute("mapping", lm);
        model.addAttribute("fields", FieldMeta.of(targetClass));
        return "mapping";
    }

    /**
     * Live recompute — never consumes a sequence number, never returns 500.
     * Body: {{@code aBase64}, {@code filename}, {@code inputs}}.
     * Returns {{@code target}, {@code checks}, {@code numero_provisoire},
     * optional {@code error}}.
     */
    @PostMapping("/mapping/{id}/preview")
    @ResponseBody
    public Map<String, Object> preview(@PathVariable String id,
                                       @RequestBody Map<String, Object> body) {
        LoadedMapping lm = loader.byId(id).orElse(null);
        if (lm == null) return Map.of("error", "Transformation inconnue : " + id,
                                       "target", Map.of(), "checks", List.of());
        try {
            SourceDocument sd = readSource(body);
            Generator.Output out = generator.generate(lm, sd, inputsOf(body), /*dryRun*/ true);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("numero_provisoire", out.sequenceDisplay());
            result.put("target", out.target());
            result.put("checks", out.checks());
            return result;
        } catch (IllegalArgumentException e) {
            // Mapping.read threw a French error → return 200 + {error, ...} so the UI can show it inline.
            return Map.of(
                "error",             e.getMessage(),
                "target",            Map.of(),
                "checks",            List.of(),
                "numero_provisoire", ""
            );
        } catch (Exception e) {
            return Map.of(
                "error",             "Erreur serveur : " + e.getMessage(),
                "target",            Map.of(),
                "checks",            List.of(),
                "numero_provisoire", ""
            );
        }
    }

    @PostMapping("/mapping/{id}/render")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> render(@PathVariable String id,
                                                      @RequestBody Map<String, Object> body) {
        LoadedMapping lm = loader.byId(id).orElse(null);
        if (lm == null)
            return ResponseEntity.badRequest().body(Map.of("error", "Transformation inconnue : " + id));
        try {
            SourceDocument sd = readSource(body);
            Generator.Output out = generator.generate(lm, sd, inputsOf(body), /*dryRun*/ false);
            if (out.docxBytes() == null) {
                // Any red check: 400 with a French summary + the per-check breakdown.
                List<String> failing = out.checks().stream()
                    .filter(c -> !c.passed())
                    .map(c -> c.name() + " : " + c.message())
                    .toList();
                String msg = failing.isEmpty()
                    ? "Les vérifications ont échoué."
                    : "Les vérifications ont échoué : " + String.join(" ; ", failing);
                return ResponseEntity.badRequest().body(Map.of(
                    "error",  msg,
                    "checks", out.checks(),
                    "target", out.target()
                ));
            }
            Path dir = outputDir.resolve(id);
            Files.createDirectories(dir);
            String base = out.sequenceDisplay().isBlank()
                ? "doc-" + System.currentTimeMillis()
                : out.sequenceDisplay();
            Files.write(dir.resolve(base + ".docx"), out.docxBytes());
            if (out.pdfBytes() != null) Files.write(dir.resolve(base + ".pdf"), out.pdfBytes());
            Map<String, Object> ok = new LinkedHashMap<>();
            ok.put("ok",        true);
            ok.put("numero",    out.sequenceDisplay());
            ok.put("sequence",  out.sequence());
            ok.put("timestamp", Instant.now().toString());
            ok.put("docxUrl",   "/mapping/" + id + "/download?file=" + base + ".docx");
            ok.put("pdfUrl",    out.pdfBytes() != null ? "/mapping/" + id + "/download?file=" + base + ".pdf" : "");
            ok.put("checks",    out.checks());
            ok.put("target",    out.target());
            return ResponseEntity.ok(ok);
        } catch (IllegalArgumentException e) {
            // Mapping.read failures (missing A values) → 400 with the French message.
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error",
                "Erreur serveur : " + e.getMessage()));
        }
    }

    /** History under the form — last N generated files for this mapping. */
    @GetMapping("/mapping/{id}/history")
    @ResponseBody
    public List<Map<String, Object>> history(@PathVariable String id) {
        Path dir = outputDir.resolve(id);
        if (!Files.exists(dir)) return List.of();
        try (var stream = Files.list(dir)) {
            return stream
                .filter(p -> p.getFileName().toString().endsWith(".docx"))
                .sorted(Comparator.comparing(
                    (Path p) -> readTime(p)).reversed())
                .limit(20)
                .map(p -> {
                    String base = p.getFileName().toString().replaceAll("\\.docx$", "");
                    boolean hasPdf = Files.exists(p.resolveSibling(base + ".pdf"));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("numero",  base);
                    m.put("docxUrl", "/mapping/" + id + "/download?file=" + base + ".docx");
                    m.put("pdfUrl",  hasPdf ? "/mapping/" + id + "/download?file=" + base + ".pdf" : "");
                    try { m.put("timestamp", Files.getLastModifiedTime(p).toInstant().toString()); }
                    catch (IOException e) { m.put("timestamp", ""); }
                    return m;
                })
                .toList();
        } catch (IOException e) { return List.of(); }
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
