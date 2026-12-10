package io.docflow.app.gen.atelier;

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
@RequestMapping("/atelier")
public class AtelierController {

    private final AtelierService service;

    public AtelierController(AtelierService service) { this.service = service; }

    // ---- main page ---------------------------------------------------------

    @GetMapping
    public String main(Model model) throws Exception {
        model.addAttribute("logicYaml",        service.getLogicYaml());
        model.addAttribute("customerYaml",     service.getCustomerYaml());
        model.addAttribute("docAHtml",         service.getDocumentAHtml());
        model.addAttribute("docBHtml",         service.getDocumentBHtml());
        model.addAttribute("docBExpectedHtml", service.getDocumentBExpectedHtml());
        model.addAttribute("examples",         service.listExamples());
        return "atelier/main";
    }

    // ---- uploads ------------------------------------------------------------

    @PostMapping("/upload-a")
    @ResponseBody
    public ResponseEntity<String> uploadA(@RequestParam("file") MultipartFile file) {
        try {
            service.loadDocumentA(file.getBytes(), file.getOriginalFilename());
            return ResponseEntity.ok(service.getDocumentAHtml());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Erreur : " + e.getMessage());
        }
    }

    @PostMapping("/upload-b")
    @ResponseBody
    public ResponseEntity<String> uploadB(@RequestParam("file") MultipartFile file) {
        try {
            service.loadDocumentB(file.getBytes(), file.getOriginalFilename());
            return ResponseEntity.ok(service.getDocumentBHtml());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Erreur : " + e.getMessage());
        }
    }

    @PostMapping("/upload-b-expected")
    @ResponseBody
    public ResponseEntity<String> uploadBExpected(@RequestParam("file") MultipartFile file) {
        try {
            service.loadDocumentBExpected(file.getBytes(), file.getOriginalFilename());
            return ResponseEntity.ok(service.getDocumentBExpectedHtml());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Erreur : " + e.getMessage());
        }
    }

    // ---- examples -----------------------------------------------------------

    @PostMapping("/examples/add")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> addExample(@RequestParam("file") MultipartFile file) {
        try {
            TestReport report = service.addExample(file.getBytes(), file.getOriginalFilename());
            return ResponseEntity.ok(Map.of(
                "passed",   report.allPassed(),
                "examples", service.listExamples()
            ));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/examples")
    @ResponseBody
    public List<String> listExamples() { return service.listExamples(); }

    @DeleteMapping("/examples/{name}")
    @ResponseBody
    public ResponseEntity<String> removeExample(@PathVariable String name) {
        try {
            service.removeExample(name);
            return ResponseEntity.ok("Exemple " + name + " supprimé.");
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body("Erreur : " + e.getMessage());
        }
    }

    // ---- YAML editors -------------------------------------------------------

    @PostMapping(value = "/logic-yaml", consumes = MediaType.TEXT_PLAIN_VALUE)
    @ResponseBody
    public ResponseEntity<String> saveLogicYaml(@RequestBody String yaml) {
        try {
            service.updateLogicYaml(yaml);
            return ResponseEntity.ok("Sauvegardé.");
        } catch (AtelierException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PostMapping(value = "/customer-yaml", consumes = MediaType.TEXT_PLAIN_VALUE)
    @ResponseBody
    public ResponseEntity<String> saveCustomerYaml(@RequestBody String yaml) {
        try {
            service.updateCustomerYaml(yaml);
            return ResponseEntity.ok("Sauvegardé.");
        } catch (AtelierException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping("/logic-yaml")
    @ResponseBody
    public ResponseEntity<String> getLogicYaml() {
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(service.getLogicYaml());
    }

    @GetMapping("/customer-yaml")
    @ResponseBody
    public ResponseEntity<String> getCustomerYaml() {
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(service.getCustomerYaml());
    }

    // ---- value expansion (Phase 2e) ----------------------------------------

    @PostMapping("/expand-value")
    @ResponseBody
    public ResponseEntity<ValueSelection> expandValue(@RequestBody Map<String, Object> body) {
        String line = String.valueOf(body.getOrDefault("lineText", ""));
        int offset = ((Number) body.getOrDefault("offset", 0)).intValue();
        return ResponseEntity.ok(ValueExpander.expandAt(line, offset));
    }

    @PostMapping("/expand-value/adjust")
    @ResponseBody
    public ResponseEntity<ValueSelection> adjustValue(@RequestBody Map<String, Object> body) {
        String line  = String.valueOf(body.getOrDefault("lineText", ""));
        int start    = ((Number) body.getOrDefault("start", 0)).intValue();
        int end      = ((Number) body.getOrDefault("end", 0)).intValue();
        String action = String.valueOf(body.getOrDefault("action", ""));
        return ResponseEntity.ok(ValueExpander.adjust(line, start, end, action));
    }

    // ---- click-to-map -------------------------------------------------------

    @PostMapping("/click-a")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> clickA(
            @RequestParam String fieldName,
            @RequestParam String lineText,
            @RequestParam String clickedText) {
        try {
            var reader = service.createReaderFromClick(fieldName, lineText, clickedText);
            return ResponseEntity.ok(Map.of(
                "field",  reader.getField(),
                "label",  reader.getLabel() != null ? reader.getLabel() : "",
                "where",  reader.getWhere().name().toLowerCase(),
                "type",   reader.getType().name().toLowerCase()
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/click-b")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> clickB(
            @RequestParam String fieldName,
            @RequestParam String clickedText,
            @RequestParam(required = false) String expectedValue) {
        try {
            ClickBResult r = service.defineFieldFromBClick(fieldName, clickedText);
            return ResponseEntity.ok(Map.of(
                "field",         r.fieldName(),
                "source",        r.source(),
                "type",          r.type(),
                "fieldCreated",  r.fieldCreated(),
                "readerCreated", r.readerCreated(),
                "message",       r.message()
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    // ---- Phase 2f: explicit-source define-field + helpers ------------------

    @PostMapping("/define-field")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> defineField(@RequestBody DefineFieldRequest req) {
        try {
            ClickBResult r = service.defineField(req);
            return ResponseEntity.ok(Map.of(
                "field",         r.fieldName(),
                "source",        r.source(),
                "type",          r.type(),
                "fieldCreated",  r.fieldCreated(),
                "readerCreated", r.readerCreated(),
                "message",       r.message()
            ));
        } catch (AtelierException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /** Returns the lines in ex-01 doc A that contain the given value, with char ranges — used
     *  by the {@code [Document A]} choice in the source dialog to highlight matches. */
    @GetMapping("/match-in-a")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> matchInA(@RequestParam String value) {
        try {
            return ResponseEntity.ok(Map.of("matches", service.findMatchesInDocA(value)));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /** Evaluates a formula against the current example's extracted values, so the
     *  {@code [Formule]} dialog can show {@code = 57 000,00 ✓} or {@code ✗ attendu …} live. */
    @PostMapping("/check-formula")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> checkFormula(@RequestBody Map<String, Object> body) {
        try {
            String formula = String.valueOf(body.getOrDefault("formula", ""));
            String expected = body.get("expectedValue") == null ? null
                : String.valueOf(body.get("expectedValue"));
            return ResponseEntity.ok(service.checkFormulaAgainstEx01(formula, expected));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", e.getMessage(), "matches", false));
        }
    }

    // ---- tester -------------------------------------------------------------

    @PostMapping("/test")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> runTest() {
        try {
            TestReport report = service.runTest();
            return ResponseEntity.ok(buildReportResponse(report));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/test-all")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> runAllTests() {
        try {
            List<TestReport> reports = service.runAllTests();
            boolean allPassed = reports.stream().allMatch(TestReport::allPassed);
            List<Map<String, Object>> exampleResults = reports.stream()
                .map(this::buildReportResponse)
                .toList();
            return ResponseEntity.ok(Map.of(
                "allPassed",      allPassed,
                "exportEnabled",  allPassed && !reports.isEmpty(),
                "examples",       exampleResults
            ));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private Map<String, Object> buildReportResponse(TestReport report) {
        return Map.of(
            "passed",        report.allPassed(),
            "exportEnabled", report.exportEnabled(),
            "fields",        report.fields().stream().map(f -> Map.of(
                "name",     f.fieldName(),
                "source",   f.source(),
                "computed", f.computedValue() != null ? f.computedValue().toString() : "",
                "expected", f.expectedValue() != null ? f.expectedValue().toString() : "",
                "matched",  f.matched(),
                "error",    f.error() != null ? f.error() : ""
            )).toList()
        );
    }

    // ---- export -------------------------------------------------------------

    @GetMapping("/export")
    public ResponseEntity<byte[]> export() {
        try {
            byte[] pkg = service.exportPackage();
            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=package.dfpkg")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(pkg);
        } catch (AtelierException e) {
            return ResponseEntity.status(403).body(e.getMessage().getBytes());
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(e.getMessage().getBytes());
        }
    }
}
