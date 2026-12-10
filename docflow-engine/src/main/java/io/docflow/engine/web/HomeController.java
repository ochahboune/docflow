package io.docflow.engine.web;

import io.docflow.api.doc.SourceDocument;
import io.docflow.engine.load.LoadedMapping;
import io.docflow.engine.load.MappingLoader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
        // Infer target class via a dummy map call — the generator does this too.
        Class<?> targetClass = inferTargetClass(lm);
        model.addAttribute("mapping", lm);
        model.addAttribute("fields", FieldMeta.of(targetClass));
        return "mapping";
    }

    @PostMapping("/mapping/{id}/extract")
    @ResponseBody
    public Map<String, Object> extract(@PathVariable String id,
                                       @RequestParam("file") MultipartFile file) throws Exception {
        LoadedMapping lm = loader.byId(id).orElseThrow();
        SourceDocument sd = generator.read(file.getBytes(),
            file.getOriginalFilename() != null ? file.getOriginalFilename() : "a.docx");
        // Just return the fields from an empty render so FROM_SOURCE values pre-fill.
        Generator.Output out = generator.generate(lm, sd, Map.of(), true);
        return out.target();
    }

    @PostMapping("/mapping/{id}/render")
    @ResponseBody
    public Map<String, Object> render(@PathVariable String id,
                                      @RequestBody Map<String, Object> body) throws Exception {
        LoadedMapping lm = loader.byId(id).orElseThrow();
        @SuppressWarnings("unchecked")
        Map<String, String> inputs = (Map<String, String>) body.getOrDefault("inputs", Map.of());
        String aBase64 = (String) body.get("aBase64");
        byte[] aBytes = aBase64 != null
            ? java.util.Base64.getDecoder().decode(aBase64)
            : new byte[0];
        SourceDocument sd = generator.read(aBytes,
            String.valueOf(body.getOrDefault("filename", "a.docx")));
        Generator.Output out = generator.generate(lm, sd, inputs, false);
        if (out.docxBytes() == null) {
            // Checks failed — report
            return Map.of(
                "ok", false,
                "checks", out.checks(),
                "target", out.target()
            );
        }
        // Save to output/<mapping>/<numero>.docx
        Path dir = outputDir.resolve(id);
        Files.createDirectories(dir);
        String base = out.sequenceDisplay().isBlank()
            ? "doc-" + System.currentTimeMillis()
            : out.sequenceDisplay();
        Files.write(dir.resolve(base + ".docx"), out.docxBytes());
        if (out.pdfBytes() != null) Files.write(dir.resolve(base + ".pdf"), out.pdfBytes());
        return Map.of(
            "ok",       true,
            "numero",   out.sequenceDisplay(),
            "sequence", out.sequence(),
            "docxUrl",  "/mapping/" + id + "/download?file=" + base + ".docx",
            "pdfUrl",   out.pdfBytes() != null ? "/mapping/" + id + "/download?file=" + base + ".pdf" : "",
            "checks",   out.checks(),
            "target",   out.target()
        );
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
