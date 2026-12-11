package io.docflow.engine.web;

import io.docflow.engine.docs.DocumentService;
import io.docflow.engine.docs.DocumentStore;
import io.docflow.engine.licence.LicenceService;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** CRUD-ish API around {@link DocumentStore}. The UI's History tab talks
 *  exclusively to this controller; the per-mapping page only talks to
 *  /mapping/{id}/preview + /render. */
@RestController
@RequestMapping("/api/v1")
public class DocumentsController {

    private final DocumentService                       service;
    private final LicenceService                        licence;
    private final io.docflow.engine.backup.BackupService backup;
    private final io.docflow.engine.modules.ModuleInstallService modules;

    public DocumentsController(DocumentService service, LicenceService licence,
                               io.docflow.engine.backup.BackupService backup,
                               io.docflow.engine.modules.ModuleInstallService modules) {
        this.service = service;
        this.licence = licence;
        this.backup = backup;
        this.modules = modules;
    }

    /** Guard that blocks state-changing endpoints when the licence is
     *  expired past grace, bound to another machine, missing, invalid,
     *  the clock rolled back, OR a backup restore is in flight. */
    private ResponseEntity<Map<String, Object>> readOnlyGuard() {
        if (backup.restoreInProgress())
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                "error", "Restauration en cours — réessayez dans quelques secondes."));
        LicenceService.State s = licence.state();
        if (!s.isReadOnly()) return null;
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
            "error", s.bannerMessage()
        ));
    }

    // ── issue / cancel / delete / duplicate ────────────────────────────

    @PostMapping("/documents/{id}/issue")
    public ResponseEntity<Map<String, Object>> issue(
            @PathVariable String id,
            @RequestParam(defaultValue = "false") boolean force) {
        ResponseEntity<Map<String, Object>> blocked = readOnlyGuard();
        if (blocked != null) return blocked;
        // "À valider" gate: after a major-version bump the module is locked
        // to drafts only until the operator validates it in À propos.
        try {
            String mappingId = service.mappingIdOfDraft(id);
            if (mappingId != null && modules.isPendingValidation(mappingId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "error", "Modèle « " + mappingId + " » en attente de "
                           + "validation (version majeure installée). "
                           + "Cliquez « Valider ce modèle » dans À propos "
                           + "pour reprendre l'émission."));
            }
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        }
        try {
            DocumentService.IssueResult res = service.issue(id, force);
            if (!res.ok() && res.warning() != null) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "warning",  res.warning(),
                    "conflict", conflictJson(res.conflict())
                ));
            }
            if (!res.ok()) {
                return ResponseEntity.badRequest().body(Map.of("error", res.error()));
            }
            return ResponseEntity.ok(docJson(res.document()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error",
                "Erreur serveur : " + e.getMessage()));
        }
    }

    @PostMapping("/documents/{id}/cancel")
    public ResponseEntity<Map<String, Object>> cancel(@PathVariable String id) {
        ResponseEntity<Map<String, Object>> blocked = readOnlyGuard();
        if (blocked != null) return blocked;
        try {
            DocumentStore.Document avoir = service.cancelByAvoir(id);
            return ResponseEntity.ok(docJson(avoir));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error",
                "Erreur serveur : " + e.getMessage()));
        }
    }

    @DeleteMapping("/documents/{id}")
    public ResponseEntity<Map<String, Object>> delete(@PathVariable String id) {
        boolean ok = service.deleteDraft(id);
        if (!ok) return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
            "error", "Seul un BROUILLON peut être supprimé."));
        return ResponseEntity.ok(Map.of("deleted", id));
    }

    @PostMapping("/documents/{id}/duplicate")
    public ResponseEntity<Map<String, Object>> duplicate(@PathVariable String id) {
        try {
            DocumentStore.Document d = service.duplicateAsDraft(id);
            return ResponseEntity.ok(docJson(d));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error",
                "Erreur serveur : " + e.getMessage()));
        }
    }

    // ── history list + CSV ────────────────────────────────────────────

    @GetMapping("/history")
    public Map<String, Object> history(
            @RequestParam(required = false) String mapping,
            @RequestParam(required = false) String client,
            @RequestParam(required = false) String periode,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q) {
        DocumentStore.Filter f = new DocumentStore.Filter(mapping, client, periode, status, q);
        List<DocumentStore.Document> docs = service.store().search(f);
        DocumentStore.Totals t = service.store().totalsOf(docs);
        return Map.of(
            "documents", docs.stream().map(DocumentsController::docJson).toList(),
            "totals", Map.of(
                "ht",    t.ht(),
                "tva",   t.tva(),
                "ttc",   t.ttc(),
                "count", t.count()
            )
        );
    }

    /** Separator is {@code ';'} so French Excel opens the file cleanly;
     *  that forces numbers to use the comma as decimal separator. Dates use
     *  {@code dd/MM/yyyy} (the document date, from {@code inputsJson.date_facture}
     *  when present, else {@code created_at}). "Émise le" carries the actual
     *  server-side timestamp so you can tell when it was clicked, separate
     *  from when the invoice is dated. The TOTAL row has three leading empty
     *  columns so TOTAL lands under "Client", lining up with the money cells
     *  beneath. */
    @GetMapping(value = "/history/export.csv", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<byte[]> exportCsv(
            @RequestParam(required = false) String mapping,
            @RequestParam(required = false) String client,
            @RequestParam(required = false) String periode,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q,
            @RequestParam(required = false, defaultValue = "false") boolean excludeAnnulees) {
        List<DocumentStore.Document> docs = service.store().search(
            new DocumentStore.Filter(mapping, client, periode, status, q));
        if (excludeAnnulees) {
            docs = docs.stream()
                .filter(d -> d.status() != DocumentStore.Status.ANNULEE
                          && d.referencesNumero() == null) // drop avoirs too
                .toList();
        }
        DocumentStore.Totals t = service.store().totalsOf(docs);
        StringBuilder sb = new StringBuilder();
        sb.append("Numéro;Date;Émise le;Client;Période;HT;TVA;TTC;Net;Statut\n");
        var ts = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(io.docflow.engine.util.Zones.app());
        for (var d : docs) {
            BigDecimal net = net(d);
            sb.append(csv(d.numero() == null ? "" : d.numero())).append(';');
            sb.append(csv(dateFacture(d))).append(';');
            sb.append(d.createdAt() == null ? "" : ts.format(d.createdAt())).append(';');
            sb.append(csv(d.client())).append(';');
            sb.append(csv(d.periode())).append(';');
            sb.append(fr(d.montantHt())).append(';');
            sb.append(fr(d.montantTva())).append(';');
            sb.append(fr(d.montantTtc())).append(';');
            sb.append(fr(net)).append(';');
            sb.append(d.status().name()).append('\n');
        }
        // leading ";;;" so "TOTAL" sits under the "Client" column
        sb.append(";;;TOTAL;;")
          .append(fr(t.ht())).append(';')
          .append(fr(t.tva())).append(';')
          .append(fr(t.ttc())).append(';')
          .append(fr(t.ttc())).append(";\n");  // Net column total = TTC total (same semantics)
        byte[] bytes = sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"docflow-history.csv\"")
            .body(bytes);
    }

    /** Net per row = TTC (same semantics as "what we billed on this row").
     *  For avoirs it's already negative — the sum of invoice + avoir = 0. */
    private static BigDecimal net(DocumentStore.Document d) {
        return d.montantTtc() == null ? null : d.montantTtc();
    }

    /** Extract {@code date_facture} from the stored inputs_json; fall back
     *  to created_at (dd/MM/yyyy) when the mapping has no such field. */
    private static String dateFacture(DocumentStore.Document d) {
        if (d.inputsJson() != null && !d.inputsJson().isBlank()) {
            try {
                com.fasterxml.jackson.databind.ObjectMapper om =
                    new com.fasterxml.jackson.databind.ObjectMapper();
                @SuppressWarnings("unchecked")
                Map<String, Object> m = om.readValue(d.inputsJson(), Map.class);
                Object v = m.get("date_facture");
                if (v != null && !v.toString().isBlank()) return v.toString();
            } catch (Exception ignored) {}
        }
        if (d.createdAt() == null) return "";
        return java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")
            .withZone(io.docflow.engine.util.Zones.app()).format(d.createdAt());
    }

    /** Render amounts in fr-FR style: "63 000,00" / "-63 000,00". Null → "". */
    private static String fr(BigDecimal bd) {
        if (bd == null) return "";
        java.text.DecimalFormatSymbols sy =
            new java.text.DecimalFormatSymbols(java.util.Locale.US);
        sy.setGroupingSeparator(' ');
        sy.setDecimalSeparator(',');
        return new java.text.DecimalFormat("#,##0.00;-#,##0.00", sy).format(bd);
    }

    // ── file downloads ────────────────────────────────────────────────

    @GetMapping("/documents/{id}/docx")
    public ResponseEntity<byte[]> docx(@PathVariable String id) throws IOException {
        return download(id, true);
    }

    @GetMapping("/documents/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable String id) throws IOException {
        return download(id, false);
    }

    private ResponseEntity<byte[]> download(String id, boolean docx) throws IOException {
        DocumentStore.Document d = service.store().findById(id).orElse(null);
        if (d == null) return ResponseEntity.notFound().build();
        String path = docx ? d.docxPath() : d.pdfPath();
        if (path == null) return ResponseEntity.notFound().build();
        Path p = Path.of(path);
        if (!Files.exists(p)) return ResponseEntity.notFound().build();
        String fname = (d.numero() != null && !d.numero().isBlank()
            ? d.numero() : "brouillon-" + id.substring(0, 8))
            + (docx ? ".docx" : ".pdf");
        MediaType ct = docx ? MediaType.APPLICATION_OCTET_STREAM : MediaType.APPLICATION_PDF;
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fname + "\"")
            .contentType(ct)
            .body(Files.readAllBytes(p));
    }

    // ── helpers ───────────────────────────────────────────────────────

    static Map<String, Object> docJson(DocumentStore.Document d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id",                d.id());
        m.put("mappingId",         d.mappingId());
        m.put("status",            d.status().name());
        m.put("numero",            d.numero());
        m.put("client",            d.client());
        m.put("periode",           d.periode());
        m.put("montantHt",         d.montantHt());
        m.put("montantTva",        d.montantTva());
        m.put("montantTtc",        d.montantTtc());
        m.put("referencesNumero",  d.referencesNumero());
        m.put("createdAt",         d.createdAt() == null ? null : d.createdAt().toString());
        m.put("updatedAt",         d.updatedAt() == null ? null : d.updatedAt().toString());
        m.put("docxUrl",           d.docxPath() == null ? null : "/api/v1/documents/" + d.id() + "/docx");
        m.put("pdfUrl",            d.pdfPath()  == null ? null : "/api/v1/documents/" + d.id() + "/pdf");
        return m;
    }

    static Map<String, Object> conflictJson(DocumentStore.Document c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id",      c.id());
        m.put("numero",  c.numero());
        m.put("client",  c.client());
        m.put("periode", c.periode());
        return m;
    }

    private static String csv(String s) {
        if (s == null) return "";
        if (s.contains(";") || s.contains("\"") || s.contains("\n"))
            return '"' + s.replace("\"", "\"\"") + '"';
        return s;
    }
    private static String nz(BigDecimal bd) { return bd == null ? "" : bd.toPlainString(); }
}

