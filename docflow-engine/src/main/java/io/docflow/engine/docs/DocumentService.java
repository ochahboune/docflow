package io.docflow.engine.docs;

import io.docflow.api.CheckResult;
import io.docflow.api.Inputs;
import io.docflow.api.Mapping;
import io.docflow.api.SourceRole;
import io.docflow.api.Sources;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.render.PdfConverter;
import io.docflow.api.render.Renderer;
import io.docflow.engine.load.LoadedMapping;
import io.docflow.engine.seq.H2SequenceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.nio.file.*;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Orchestration layer on top of {@link DocumentStore} + {@link H2SequenceStore}:
 *  create draft, issue (allocate sequence atomically + re-render clean),
 *  cancel (generate avoir), duplicate, delete. */
@Component
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

    private final DocumentStore    store;
    private final H2SequenceStore  sequences;
    private final PdfConverter     pdf;
    private final Path             outputDir;

    public DocumentService(DocumentStore store, H2SequenceStore sequences, PdfConverter pdf,
                           @Value("${docflow.output-dir:./output}") String outputDir) throws Exception {
        this.store = store;
        this.sequences = sequences;
        this.pdf = pdf;
        this.outputDir = Path.of(outputDir).toAbsolutePath();
        Files.createDirectories(this.outputDir);
    }

    public record DraftResult(
        boolean ok,
        String error,
        DocumentStore.Document document,
        Map<String, Object> target,
        List<CheckResult> checks,
        boolean hasPdf
    ) {}

    public record IssueResult(
        boolean ok,
        String error,
        DocumentStore.Document document,
        String warning,          // populated when period-guard tripped and force=false
        DocumentStore.Document conflict
    ) {}

    // ── public API ────────────────────────────────────────────────────

    /** Legacy single-source entry point kept for backward-compat with the
     *  existing per-mapping page / tests. Wraps the document under role
     *  {@code "source"} and delegates to the multi-source variant. */
    public DraftResult saveDraft(LoadedMapping lm, SourceDocument sd,
                                 Map<String, String> inputs,
                                 String aBase64, String sourceName) throws Exception {
        return saveDraft(lm, Sources.of("source", sd), inputs,
            Map.of("source", new RawSource(aBase64, sourceName)));
    }

    /** Record used to persist each role's raw bytes (base64) + original filename
     *  so the engine can re-render on issue / cancel / duplicate without the
     *  UI re-uploading. */
    public record RawSource(String base64, String filename) {}

    public DraftResult saveDraft(LoadedMapping lm, Sources sources,
                                 Map<String, String> inputs,
                                 Map<String, RawSource> rawSources) throws Exception {
        @SuppressWarnings({"rawtypes", "unchecked"})
        Mapping m = lm.mapping();
        Object sourceDto = m.read(sources);
        // Use the provisional numero so poi-tl doesn't complain about an empty tag,
        // but store numero=null on the draft row.
        int year = LocalDate.now().getYear();
        SeqField seq = findSequence(inferTargetClass(lm));
        Map<String, String> enriched = new LinkedHashMap<>(inputs);
        if (seq != null) {
            String provisoire = formatSequence(seq.format(), year,
                sequences.peek(lm.id(), seq.prefix(), year));
            enriched.put(seq.name(), provisoire);
        }
        Object target = m.map(sourceDto, Inputs.of(enriched));
        @SuppressWarnings("unchecked")
        List<CheckResult> checks = m.checks(target);
        Map<String, Object> targetMap = Renderer.fieldsAsMap(target);

        if (checks.stream().anyMatch(c -> !c.passed())) {
            String msg = "Les vérifications ont échoué : " + checks.stream()
                .filter(c -> !c.passed()).map(c -> c.name() + " : " + c.message())
                .reduce((a, b) -> a + " ; " + b).orElse("");
            return new DraftResult(false, msg, null, targetMap, checks, false);
        }

        byte[] templateBytes = loadTemplate(lm);
        byte[] docxBytes = Renderer.renderDocx(templateBytes, target);
        byte[] docxWithWatermark = DraftWatermark.applyDocx(docxBytes);
        byte[] pdfBytes = null;
        try {
            pdfBytes = pdf.convert(docxWithWatermark);
            if (pdfBytes != null) pdfBytes = DraftWatermark.applyPdf(pdfBytes);
        } catch (Exception pdfFail) {
            log.warn("PDF conversion failed for draft: {}", pdfFail.getMessage());
        }

        String id = UUID.randomUUID().toString();
        Path dir = outputDir.resolve(lm.id()).resolve("drafts");
        Files.createDirectories(dir);
        Path docxPath = dir.resolve(id + ".docx");
        Path pdfPath  = pdfBytes != null ? dir.resolve(id + ".pdf") : null;
        Files.write(docxPath, docxWithWatermark);
        if (pdfPath != null) Files.write(pdfPath, pdfBytes);

        // Keep the legacy single-source columns populated when there IS a
        // "source" entry — the per-mapping page + older tests read them.
        RawSource primary = rawSources.get("source");
        DocumentStore.Document d = new DocumentStore.Document(
            id, lm.id(), DocumentStore.Status.BROUILLON,
            null, null, null, null,
            readStr(targetMap, "client", "client_final"),
            readStr(targetMap, "periode", "mois"),
            readAmount(targetMap, "montant_ht"),
            readAmount(targetMap, "montant_tva"),
            readAmount(targetMap, "montant_ttc"),
            null, null,
            inputsJson(inputs),
            primary == null ? null : primary.base64(),
            primary == null ? null : primary.filename(),
            rawSourcesToJson(rawSources),
            docxPath.toString(),
            pdfPath == null ? null : pdfPath.toString(),
            null, null,       // docxSha256 + pdfSha256: only stamped at EMISE
            // mapping_version is locked at draft creation so a later module
            // update never silently reinterprets existing drafts.
            lm.version(),
            null, null
        );
        DocumentStore.Document saved = store.insert(d);
        return new DraftResult(true, null, saved, targetMap, checks, pdfPath != null);
    }

    /** Return the mapping id for a draft id, or {@code null} if the draft is
     *  unknown. Used by the issue endpoint to look up the mapping before it
     *  decides whether a pending-validation gate applies. */
    public String mappingIdOfDraft(String draftId) {
        return store.findById(draftId).map(DocumentStore.Document::mappingId).orElse(null);
    }

    /** Allocate the next number for the mapping's sequence, re-render the
     *  template WITHOUT watermark, replace files, flip the draft to EMISE —
     *  all in one atomic sequence transaction. */
    public IssueResult issue(String draftId, boolean force) throws Exception {
        DocumentStore.Document draft = store.findById(draftId)
            .orElseThrow(() -> new IllegalArgumentException("Document inconnu : " + draftId));
        if (draft.status() != DocumentStore.Status.BROUILLON)
            throw new IllegalStateException("Only drafts can be issued. Current status: " + draft.status());

        // Period guard
        if (!force) {
            Optional<DocumentStore.Document> conflict =
                store.findEmiseForPeriod(draft.mappingId(), draft.client(), draft.periode());
            if (conflict.isPresent()) {
                return new IssueResult(false, null, null,
                    "Une facture EMISE existe déjà pour " + draft.client()
                      + " · " + draft.periode()
                      + " (" + conflict.get().numero() + ").",
                    conflict.get());
            }
        }
        return doIssue(draft);
    }

    private IssueResult doIssue(DocumentStore.Document draft) throws Exception {
        // We need the LoadedMapping to re-render. Look it up by id.
        var loaderOpt = io.docflow.engine.util.SpringBeans.current(io.docflow.engine.load.MappingLoader.class);
        var lm = loaderOpt.flatMap(l -> l.byId(draft.mappingId()))
            .orElseThrow(() -> new IllegalStateException("Mapping not loaded: " + draft.mappingId()));

        Class<?> targetClass = inferTargetClass(lm);
        SeqField seq = findSequence(targetClass);
        if (seq == null) throw new IllegalStateException(
            "Mapping " + draft.mappingId() + " has no @Sequence field — cannot issue.");

        int year = LocalDate.now().getYear();
        Sources rehydrated = rehydrateSources(draft);
        Map<String, String> inputs = inputsFromJson(draft.inputsJson());
        byte[] templateBytes = loadTemplate(lm);

        Path finalDir = outputDir.resolve(draft.mappingId());
        Files.createDirectories(finalDir);

        final String[] committedNumero = { null };
        final byte[][] committedBytes  = new byte[2][];

        int allocated = sequences.allocateAtomically(draft.mappingId(), seq.prefix(), year, next -> {
            String numero = formatSequence(seq.format(), year, next);
            Map<String, String> enriched = new LinkedHashMap<>(inputs);
            enriched.put(seq.name(), numero);
            @SuppressWarnings({"rawtypes", "unchecked"})
            Mapping m = lm.mapping();
            Object sourceDto = m.read(rehydrated);
            Object target = m.map(sourceDto, Inputs.of(enriched));
            @SuppressWarnings("unchecked")
            List<CheckResult> checks = m.checks(target);
            if (checks.stream().anyMatch(c -> !c.passed()))
                throw new IllegalStateException("Re-render for issue failed checks");

            byte[] docxBytes = Renderer.renderDocx(templateBytes, target);
            byte[] pdfBytes  = null;
            try { pdfBytes = pdf.convert(docxBytes); }
            catch (Exception ex) { log.warn("PDF convert failed on issue: {}", ex.getMessage()); }

            Path docxPath = finalDir.resolve(numero + ".docx");
            Path pdfPath  = pdfBytes == null ? null : finalDir.resolve(numero + ".pdf");
            Files.write(docxPath, docxBytes,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            if (pdfBytes != null) {
                try {
                    Files.write(pdfPath, pdfBytes,
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                } catch (Exception pdfFail) {
                    try { Files.deleteIfExists(docxPath); } catch (Exception ignored) {}
                    throw pdfFail;
                }
            }

            String docxSha = sha256(docxBytes);
            String pdfSha  = pdfBytes == null ? null : sha256(pdfBytes);
            try (Connection c = DriverManager.getConnection(store.jdbcUrl(), "sa", "")) {
                store.markIssued(c, draft.id(), numero, seq.prefix(), year, next,
                    docxPath.toString(), pdfPath == null ? null : pdfPath.toString(),
                    docxSha, pdfSha);
            }
            // Clean up the draft files — they're superseded by the final ones.
            try { if (draft.docxPath() != null) Files.deleteIfExists(Path.of(draft.docxPath())); }
            catch (Exception ignored) {}
            try { if (draft.pdfPath()  != null) Files.deleteIfExists(Path.of(draft.pdfPath())); }
            catch (Exception ignored) {}

            committedNumero[0] = numero;
            committedBytes[0]  = docxBytes;
            committedBytes[1]  = pdfBytes;
        });

        DocumentStore.Document reloaded = store.findById(draft.id()).orElseThrow();
        return new IssueResult(true, null, reloaded, null, null);
    }

    public boolean deleteDraft(String id) {
        DocumentStore.Document d = store.findById(id).orElse(null);
        if (d == null) return false;
        if (d.status() != DocumentStore.Status.BROUILLON) return false;
        try {
            if (d.docxPath() != null) Files.deleteIfExists(Path.of(d.docxPath()));
            if (d.pdfPath()  != null) Files.deleteIfExists(Path.of(d.pdfPath()));
        } catch (Exception ignored) {}
        return store.deleteDraft(id);
    }

    public DocumentStore.Document duplicateAsDraft(String sourceId) throws Exception {
        DocumentStore.Document src = store.findById(sourceId)
            .orElseThrow(() -> new IllegalArgumentException("Document inconnu : " + sourceId));
        var loaderOpt = io.docflow.engine.util.SpringBeans.current(io.docflow.engine.load.MappingLoader.class);
        var lm = loaderOpt.flatMap(l -> l.byId(src.mappingId()))
            .orElseThrow(() -> new IllegalStateException("Mapping not loaded: " + src.mappingId()));
        Sources sources = rehydrateSources(src);
        Map<String, RawSource> raw = parseRawSources(src);
        Map<String, String> inputs = inputsFromJson(src.inputsJson());
        DraftResult dr = saveDraft(lm, sources, inputs, raw);
        if (!dr.ok()) throw new IllegalStateException("Duplicate failed: " + dr.error());
        return dr.document();
    }

    /** Create an avoir referencing an EMISE invoice. Allocates the next AV- number,
     *  re-renders the same template with NEGATIVE amounts, flips the invoice to ANNULEE.
     *  Throws if the invoice isn't EMISE. */
    public DocumentStore.Document cancelByAvoir(String invoiceId) throws Exception {
        DocumentStore.Document inv = store.findById(invoiceId)
            .orElseThrow(() -> new IllegalArgumentException("Document inconnu : " + invoiceId));
        if (inv.status() != DocumentStore.Status.EMISE)
            throw new IllegalStateException("Only EMISE invoices can be cancelled. Current status: " + inv.status());

        var loaderOpt = io.docflow.engine.util.SpringBeans.current(io.docflow.engine.load.MappingLoader.class);
        var lm = loaderOpt.flatMap(l -> l.byId(inv.mappingId()))
            .orElseThrow(() -> new IllegalStateException("Mapping not loaded: " + inv.mappingId()));
        Class<?> targetClass = inferTargetClass(lm);
        SeqField mainSeq = findSequence(targetClass);
        if (mainSeq == null) throw new IllegalStateException("No @Sequence on " + inv.mappingId());

        int year = LocalDate.now().getYear();
        // Avoir sequence uses a hard-coded "AV-{yyyy}-{seq:3}" format.
        String avFormat = "AV-{yyyy}-{seq:3}";
        String avPrefix = "AV";

        Sources rehydrated = rehydrateSources(inv);
        Map<String, String> baseInputs = inputsFromJson(inv.inputsJson());
        byte[] templateBytes = loadTemplate(lm);
        Path avDir = outputDir.resolve(inv.mappingId()).resolve("avoirs");
        Files.createDirectories(avDir);

        String avoirId = UUID.randomUUID().toString();
        final String[] numHolder = new String[1];
        final Path[] pathHolder = new Path[2];

        int allocated = sequences.allocateAtomically(inv.mappingId(), avPrefix, year, next -> {
            String numero = formatSequence(avFormat, year, next);
            numHolder[0] = numero;
            // Re-render with avoir numbering + negated amounts.
            Map<String, String> enriched = new LinkedHashMap<>(baseInputs);
            enriched.put(mainSeq.name(), numero);
            @SuppressWarnings({"rawtypes", "unchecked"})
            Mapping m = lm.mapping();
            Object sourceDto = m.read(rehydrated);
            Object target = m.map(sourceDto, Inputs.of(enriched));
            Object negated = AvoirNegator.negateAmounts(target);
            byte[] docxBytes = Renderer.renderDocx(templateBytes, negated);
            byte[] pdfBytes  = null;
            try { pdfBytes = pdf.convert(docxBytes); }
            catch (Exception ex) { log.warn("PDF convert failed on avoir: {}", ex.getMessage()); }
            Path docxPath = avDir.resolve(avoirId + ".docx");
            Path pdfPath  = pdfBytes == null ? null : avDir.resolve(avoirId + ".pdf");
            Files.write(docxPath, docxBytes,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            if (pdfBytes != null) Files.write(pdfPath, pdfBytes,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            pathHolder[0] = docxPath; pathHolder[1] = pdfPath;

            DocumentStore.Document avoir = new DocumentStore.Document(
                avoirId, inv.mappingId(), DocumentStore.Status.EMISE,
                numero, avPrefix, year, next,
                inv.client(), inv.periode(),
                inv.montantHt()  == null ? null : inv.montantHt().negate(),
                inv.montantTva() == null ? null : inv.montantTva().negate(),
                inv.montantTtc() == null ? null : inv.montantTtc().negate(),
                inv.id(), inv.numero(),
                inv.inputsJson(),
                inv.sourceAB64(),
                inv.sourceName(),
                inv.sourcesJson(),
                docxPath.toString(),
                pdfPath == null ? null : pdfPath.toString(),
                sha256(docxBytes),
                pdfBytes == null ? null : sha256(pdfBytes),
                // The avoir is bound to the SAME module version that issued
                // the invoice it cancels — otherwise a module upgrade between
                // issue and cancel could produce an avoir whose amounts don't
                // match the original row.
                inv.mappingVersion(),
                null, null
            );
            store.insert(avoir);
            // Flip the original invoice
            store.markCancelled(inv.id());
        });

        return store.findById(avoirId).orElseThrow();
    }

    // ── store accessors ──────────────────────────────────────────────

    public DocumentStore store() { return store; }

    // ── helpers ──────────────────────────────────────────────────────

    private static BigDecimal readAmount(Map<String, Object> target, String key) {
        Object v = target.get(key);
        if (v == null) return null;
        String s = v.toString().trim();
        if (s.isEmpty()) return null;
        String cleaned = s.replace("DH", "").replace(" ", "").replace(" ", "").trim();
        if (cleaned.contains(",") && cleaned.contains(".")) cleaned = cleaned.replace(",", "");
        else if (cleaned.contains(","))                     cleaned = cleaned.replace(",", ".");
        try { return new BigDecimal(cleaned); } catch (NumberFormatException e) { return null; }
    }

    private static String readStr(Map<String, Object> target, String... keys) {
        for (String k : keys) {
            Object v = target.get(k);
            if (v != null && !v.toString().isBlank()) return v.toString();
        }
        return "";
    }

    static String inputsJson(Map<String, String> inputs) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (var e : inputs.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(esc(e.getKey())).append("\":\"")
              .append(esc(e.getValue() == null ? "" : e.getValue())).append('"');
        }
        return sb.append('}').toString();
    }

    @SuppressWarnings("unchecked")
    static Map<String, String> inputsFromJson(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            com.fasterxml.jackson.databind.ObjectMapper om = new com.fasterxml.jackson.databind.ObjectMapper();
            return om.readValue(json, Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    static String sha256(byte[] bytes) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(bytes);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return null; }
    }

    private SourceDocument readSource(byte[] bytes, String filename) throws Exception {
        Locale l = Locale.forLanguageTag("fr-MA");
        return filename.toLowerCase().endsWith(".pdf")
            ? io.docflow.api.read.PdfReader.read(bytes, l)
            : io.docflow.api.read.DocxReader.read(bytes, l);
    }

    // ── multi-source serialisation ──────────────────────────────────

    /** Serialise {@code {role: RawSource}} as a flat JSON blob. */
    static String rawSourcesToJson(Map<String, RawSource> raw) {
        if (raw == null || raw.isEmpty()) return null;
        try {
            com.fasterxml.jackson.databind.ObjectMapper om = new com.fasterxml.jackson.databind.ObjectMapper();
            var out = new LinkedHashMap<String, Map<String, String>>();
            for (var e : raw.entrySet()) {
                if (e.getValue() == null) continue;
                var inner = new LinkedHashMap<String, String>();
                inner.put("base64",   e.getValue().base64());
                inner.put("filename", e.getValue().filename());
                out.put(e.getKey(), inner);
            }
            return om.writeValueAsString(out);
        } catch (Exception e) { return null; }
    }

    /** Pull {role → RawSource} back from the doc row. Falls back to the
     *  legacy {@code source_a_b64 + source_name} columns for single-source docs
     *  authored before the sources_json column existed. */
    static Map<String, RawSource> parseRawSources(DocumentStore.Document d) {
        if (d.sourcesJson() != null && !d.sourcesJson().isBlank()) {
            try {
                com.fasterxml.jackson.databind.ObjectMapper om = new com.fasterxml.jackson.databind.ObjectMapper();
                @SuppressWarnings("unchecked")
                Map<String, Map<String, String>> raw = om.readValue(d.sourcesJson(), Map.class);
                Map<String, RawSource> out = new LinkedHashMap<>();
                for (var e : raw.entrySet()) {
                    out.put(e.getKey(), new RawSource(
                        e.getValue().get("base64"),
                        e.getValue().get("filename")));
                }
                return out;
            } catch (Exception ignored) { /* fall through */ }
        }
        // Legacy single-source
        if (d.sourceAB64() != null && !d.sourceAB64().isBlank()) {
            return Map.of("source", new RawSource(
                d.sourceAB64(),
                d.sourceName() == null ? "a.docx" : d.sourceName()));
        }
        return Map.of();
    }

    /** Parse every raw source into a {@link SourceDocument} and bundle them
     *  as a {@link Sources} ready for {@code Mapping.read(Sources)}. */
    private Sources rehydrateSources(DocumentStore.Document d) throws Exception {
        Map<String, RawSource> raw = parseRawSources(d);
        Map<String, SourceDocument> parsed = new LinkedHashMap<>();
        for (var e : raw.entrySet()) {
            byte[] bytes = Base64.getDecoder().decode(e.getValue().base64());
            String filename = e.getValue().filename();
            parsed.put(e.getKey(), readSource(bytes, filename == null ? "a.docx" : filename));
        }
        return new Sources(parsed);
    }

    private static byte[] loadTemplate(LoadedMapping lm) throws Exception {
        String path = lm.mapping().template();
        try (InputStream in = lm.loader().getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Template not found: " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            in.transferTo(out);
            return out.toByteArray();
        }
    }

    private static Class<?> inferTargetClass(LoadedMapping lm) {
        for (var t : lm.mapping().getClass().getGenericInterfaces()) {
            if (t instanceof java.lang.reflect.ParameterizedType pt
                    && pt.getRawType() == io.docflow.api.Mapping.class) {
                var args = pt.getActualTypeArguments();
                if (args.length == 2 && args[1] instanceof Class<?> c) return c;
            }
        }
        return Object.class;
    }

    private record SeqField(String name, String format, String prefix) {}

    private static SeqField findSequence(Class<?> targetClass) {
        if (!targetClass.isRecord()) return null;
        for (RecordComponent rc : targetClass.getRecordComponents()) {
            io.docflow.api.Sequence s = rc.getAnnotation(io.docflow.api.Sequence.class);
            if (s != null) {
                String prefix = s.format().replaceAll("[-_].*$", "");
                return new SeqField(rc.getName(), s.format(), prefix);
            }
        }
        return null;
    }

    private static final Pattern SEQ_W = Pattern.compile("\\{seq:(\\d+)\\}");

    private static String formatSequence(String fmt, int year, int seq) {
        String s = fmt.replace("{yyyy}", String.valueOf(year))
                      .replace("{seq}", String.valueOf(seq));
        Matcher m = SEQ_W.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) m.appendReplacement(sb,
            String.format("%0" + Integer.parseInt(m.group(1)) + "d", seq));
        m.appendTail(sb);
        return sb.toString();
    }
}
