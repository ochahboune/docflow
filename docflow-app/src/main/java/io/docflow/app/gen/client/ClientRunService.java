package io.docflow.app.gen.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.render.PdfConverterService;
import io.docflow.core.gen.engine.TransformEngine;
import io.docflow.core.gen.model.*;
import io.docflow.core.gen.pkg.DfpkgContents;
import io.docflow.core.gen.reader.*;
import io.docflow.core.gen.render.CollectionRenderConfig;
import io.docflow.core.gen.render.GenDocxRenderer;
import io.docflow.core.values.ValueParser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.*;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Service
public class ClientRunService {

    private final Path dataDir;
    private final PackageStore packageStore;
    private final PdfConverterService pdfConverterService;
    private final ObjectMapper json = new ObjectMapper();
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    @Autowired
    public ClientRunService(
            @Value("${docflow.data-dir:./docflow-data}") String dataDirStr,
            PackageStore packageStore,
            PdfConverterService pdfConverterService) throws IOException {
        this.dataDir = Path.of(dataDirStr);
        this.packageStore = packageStore;
        this.pdfConverterService = pdfConverterService;
        Files.createDirectories(dataDir.resolve("client").resolve("history"));
    }

    /** Test-only: synthesises a disabled PdfConverterService so unit tests don't need one. */
    public ClientRunService(String dataDirStr, PackageStore packageStore) throws IOException {
        this(dataDirStr, packageStore, new PdfConverterService() {
            @Override public boolean isAvailable() { return false; }
            @Override public byte[] convert(byte[] docxBytes) { return null; }
        });
    }

    // ---- field metadata for the run screen ---------------------------------

    public List<FieldInfo> prepareFields(String packageId) throws Exception {
        DfpkgContents contents = packageStore.loadPackage(packageId);
        TransformLogic logic = TransformLogic.parse(contents.logicYaml());
        CustomerConfig config = contents.customerYaml() != null
            ? CustomerConfig.parse(contents.customerYaml()) : new CustomerConfig();

        Map<String, String> labels = new HashMap<>();
        for (ReaderDef r : config.getReaders()) {
            if (r.getField() != null && r.getLabel() != null) labels.put(r.getField(), r.getLabel());
        }

        return logic.getFields().stream()
            .filter(f -> !f.isCollection()
                      && f.getSource() != FieldSource.FORMULA
                      && f.getSource() != FieldSource.SEQUENCE)
            .map(f -> {
                // Priority: logic.yaml label > customer.yaml reader label > humanized name
                String lbl = (f.getLabel() != null && !f.getLabel().isBlank())
                    ? f.getLabel()
                    : labels.getOrDefault(f.getName(), FieldNameHumanizer.humanize(f.getName()));
                return new FieldInfo(
                    f.getName(),
                    f.getType() != null ? f.getType().name().toLowerCase() : "text",
                    f.getSource() != null ? f.getSource().name().toLowerCase() : "input",
                    f.getDefaultValue() != null ? f.getDefaultValue() : "",
                    lbl
                );
            })
            .toList();
    }

    // ---- extract from document A -------------------------------------------

    public Map<String, String> extract(String packageId, byte[] docABytes, String ext) throws Exception {
        DfpkgContents contents = packageStore.loadPackage(packageId);
        CustomerConfig config = contents.customerYaml() != null
            ? CustomerConfig.parse(contents.customerYaml()) : new CustomerConfig();
        TransformLogic logic = TransformLogic.parse(contents.logicYaml());
        ReadResult readResult = switch (ext.toLowerCase()) {
            case "docx" -> DocxExtractor.extract(docABytes, config);
            case "xlsx" -> XlsxExtractor.extract(docABytes, config);
            case "pdf"  -> PdfExtractor.extract(docABytes, config);
            default     -> DocxExtractor.extract(docABytes, config);
        };

        // Build field type map for formatting
        Map<String, FieldType> fieldTypes = new HashMap<>();
        Map<String, String> fieldFormats = new HashMap<>();
        for (FieldDef f : logic.getFields()) {
            if (f.getType() != null) fieldTypes.put(f.getName(), f.getType());
            if (f.getFormat() != null) fieldFormats.put(f.getName(), f.getFormat());
        }

        Map<String, String> result = new LinkedHashMap<>();
        // Seed all FROM_A fields with blank so the UI knows doc was dropped even when a field isn't found
        for (FieldDef f : logic.getFields()) {
            if (!f.isCollection() && f.getSource() == FieldSource.FROM_A) result.put(f.getName(), "");
        }
        readResult.scalars().forEach((k, v) -> {
            if (v == null) { result.put(k, ""); return; }
            FieldType ft = fieldTypes.get(k);
            if ((ft == FieldType.AMOUNT || ft == FieldType.PERCENT) && v instanceof BigDecimal bd) {
                result.put(k, formatAmount(bd, fieldFormats.get(k)));
            } else {
                result.put(k, v.toString());
            }
        });
        return result;
    }

    // ---- generate (run the engine — preview only, no history) -----------------

    public ClientRunResult generate(String packageId, Map<String, String> fieldInputs) throws Exception {
        DfpkgContents contents = packageStore.loadPackage(packageId);
        TransformLogic logic = TransformLogic.parse(contents.logicYaml());
        TransformEngine engine = TransformEngine.load(logic);
        CustomerConfig config = contents.customerYaml() != null
            ? CustomerConfig.parse(contents.customerYaml()) : new CustomerConfig();

        // Build provided values: defaults < fieldInputs
        Map<String, Object> provided = new LinkedHashMap<>(config.getDefaults());
        provided.putAll(fieldInputs);

        // Normalize French/US-formatted numbers so the engine receives BigDecimal
        normalizeNumericInputs(logic, provided);

        // Build FROM_A label map for error messages
        Map<String, String> fromALabels = new HashMap<>();
        for (ReaderDef r : config.getReaders()) {
            if (r.getField() != null && r.getLabel() != null) fromALabels.put(r.getField(), r.getLabel());
        }

        // Build complete field label map: logic.yaml label > customer.yaml reader label > humanized name.
        Map<String, String> fieldLabels = new LinkedHashMap<>();
        for (FieldDef f : logic.getFields()) {
            if (f.isCollection()) continue;
            String lbl = (f.getLabel() != null && !f.getLabel().isBlank())
                ? f.getLabel()
                : fromALabels.getOrDefault(f.getName(), FieldNameHumanizer.humanize(f.getName()));
            fieldLabels.put(f.getName(), lbl);
        }

        // Distinguish "doc never dropped" (FROM_A keys absent) from "dropped but field not found" (key present, blank).
        // If the logic defines no FROM_A fields at all, there's no doc to drop — proceed directly.
        boolean hasFromAFields = logic.getFields().stream()
            .anyMatch(f -> !f.isCollection() && f.getSource() == FieldSource.FROM_A);
        if (hasFromAFields) {
            boolean docDropped = logic.getFields().stream()
                .filter(f -> !f.isCollection() && f.getSource() == FieldSource.FROM_A)
                .anyMatch(f -> fieldInputs.containsKey(f.getName()));
            if (!docDropped) {
                return new ClientRunResult(0, Map.of(), List.of(), false, false, true, List.of(), fieldLabels);
            }
        }

        List<Map<String, String>> fromAErrors = new ArrayList<>();
        for (FieldDef f : logic.getFields()) {
            if (!f.isCollection() && f.getSource() == FieldSource.FROM_A) {
                Object v = provided.get(f.getName());
                if (v == null || v.toString().isBlank()) {
                    String label = fromALabels.getOrDefault(f.getName(), f.getName());
                    fromAErrors.add(Map.of("field", f.getName(),
                        "message", label + " : introuvable dans le document A"));
                }
            }
        }
        if (!fromAErrors.isEmpty()) {
            return new ClientRunResult(0, Map.of(), fromAErrors, false, false, false, List.of(), fieldLabels);
        }

        // Inject SEQUENCE field values using peeked (not yet committed) sequence number — preview only
        boolean hasSeqFields = logic.getFields().stream()
            .anyMatch(f -> f.getSource() == FieldSource.SEQUENCE);
        int peekedSeq = hasSeqFields ? peekNextSequence(packageId) : 0;
        for (FieldDef f : logic.getFields()) {
            if (f.getSource() == FieldSource.SEQUENCE) {
                provided.put(f.getName(), formatSequence(
                    f.getFormat() != null ? f.getFormat() : "{seq}", peekedSeq));
            }
        }

        EvalResult evalResult = engine.evaluate(provided, Map.of());

        List<Map<String, String>> errors = evalResult.errors().stream()
            .map(e -> Map.of("field", e.fieldName(), "message", e.message()))
            .toList();
        boolean allPassed = errors.isEmpty();

        // Convert computed values to string map, applying fr-MA format for amounts
        Map<String, String> computed = new LinkedHashMap<>();
        for (FieldDef f : logic.getFields()) {
            Object v = evalResult.values().get(f.getName());
            if (v == null) continue;
            String formatted = (f.getType() == FieldType.AMOUNT || f.getType() == FieldType.PERCENT)
                ? formatAmount(v, f.getFormat())
                : v.toString();
            computed.put(f.getName(), formatted);
        }
        // Also include any extra values not in logic fields (e.g. input pass-through)
        evalResult.values().forEach((k, v) -> computed.putIfAbsent(k, v != null ? v.toString() : ""));

        // Collect sequence field names as preview fields (shown with "(provisoire)" in UI)
        List<String> previewFields = logic.getFields().stream()
            .filter(f -> f.getSource() == FieldSource.SEQUENCE)
            .map(FieldDef::getName)
            .toList();

        // No sequence commit, no history write, no DOCX render in preview mode
        // docxReady = allPassed (download available when checks pass, via renderAndAllocate)
        return new ClientRunResult(peekedSeq, computed, errors, allPassed, allPassed, false, previewFields, fieldLabels);
    }

    // ---- renderAndAllocate (commit sequence, render DOCX, write history) ----

    public RenderResult renderAndAllocate(String packageId, Map<String, String> fieldInputs) throws Exception {
        DfpkgContents contents = packageStore.loadPackage(packageId);
        TransformLogic logic = TransformLogic.parse(contents.logicYaml());
        TransformEngine engine = TransformEngine.load(logic);
        CustomerConfig config = contents.customerYaml() != null
            ? CustomerConfig.parse(contents.customerYaml()) : new CustomerConfig();

        // Determine sequence
        boolean hasSeqFields = logic.getFields().stream()
            .anyMatch(f -> f.getSource() == FieldSource.SEQUENCE);
        int sequence = hasSeqFields ? commitSequence(packageId, peekNextSequence(packageId))
                                    : consumeNextSequence(packageId);

        // Build provided values: defaults < fieldInputs + committed sequence
        Map<String, Object> provided = new LinkedHashMap<>(config.getDefaults());
        provided.putAll(fieldInputs);
        normalizeNumericInputs(logic, provided);
        for (FieldDef f : logic.getFields()) {
            if (f.getSource() == FieldSource.SEQUENCE) {
                provided.put(f.getName(), formatSequence(
                    f.getFormat() != null ? f.getFormat() : "{seq}", sequence));
            }
        }

        EvalResult evalResult = engine.evaluate(provided, Map.of());

        boolean allPassed = evalResult.errors().isEmpty();

        // Convert computed values to string map, applying fr-MA format for amounts
        Map<String, String> computed = new LinkedHashMap<>();
        for (FieldDef f : logic.getFields()) {
            Object v = evalResult.values().get(f.getName());
            if (v == null) continue;
            String formatted = (f.getType() == FieldType.AMOUNT || f.getType() == FieldType.PERCENT)
                ? formatAmount(v, f.getFormat())
                : v.toString();
            computed.put(f.getName(), formatted);
        }
        evalResult.values().forEach((k, v) -> computed.putIfAbsent(k, v != null ? v.toString() : ""));

        // Render DOCX if template available
        byte[] docxBytes = null;
        byte[] pdfBytes  = null;
        if (contents.templateDocx() != null) {
            try {
                Map<String, Object> renderValues = new LinkedHashMap<>(evalResult.values());
                for (FieldDef f : logic.getFields()) {
                    Object v = renderValues.get(f.getName());
                    if (v instanceof BigDecimal bd
                            && (f.getType() == FieldType.AMOUNT || f.getType() == FieldType.PERCENT)) {
                        renderValues.put(f.getName(), formatAmount(bd, f.getFormat()));
                    }
                }
                List<CollectionRenderConfig> configs = buildCollectionConfigs(logic);
                docxBytes = GenDocxRenderer.render(
                    contents.templateDocx(), renderValues,
                    evalResult.computedCollections(), configs);
                if (docxBytes != null) {
                    storeFile(packageId, sequence, "docx", docxBytes);
                    // Phase 4: eagerly convert to PDF so downloads are instant for both formats.
                    // PdfConverterService.convert returns null when LibreOffice is unavailable —
                    // not an error, DOCX still works.
                    try {
                        pdfBytes = pdfConverterService.convert(docxBytes);
                        if (pdfBytes != null) storeFile(packageId, sequence, "pdf", pdfBytes);
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
        }

        // Write history record
        storeRunRecord(packageId, sequence, computed, allPassed);

        return new RenderResult(sequence, docxBytes, pdfBytes, computed);
    }

    // ---- downloads ---------------------------------------------------------

    public byte[] downloadDocx(String packageId, int sequence) throws IOException {
        return loadFile(packageId, sequence, "docx");
    }

    public byte[] downloadPdf(String packageId, int sequence) throws Exception {
        byte[] docx = loadFile(packageId, sequence, "docx");
        if (docx == null) return null;
        Path cached = runFilePath(packageId, sequence, "pdf");
        if (Files.exists(cached)) return Files.readAllBytes(cached);
        byte[] pdf = pdfConverterService.convert(docx);
        if (pdf != null) Files.write(cached, pdf);
        return pdf;
    }

    /** Returns the sequence number of the latest run, or 0 if none. */
    public int latestSequence(String packageId) {
        try {
            Path p = historyDir(packageId).resolve("latest.txt");
            if (!Files.exists(p)) return 0;
            return Integer.parseInt(Files.readString(p).trim());
        } catch (Exception e) { return 0; }
    }

    // ---- history -----------------------------------------------------------

    public List<RunSummary> getHistory(String packageId) {
        Path dir = historyDir(packageId);
        if (!Files.exists(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            List<Path> jsonFiles = s
                .filter(p -> p.getFileName().toString().matches("run-\\d{4}\\.json"))
                .sorted(Comparator.reverseOrder())
                .limit(10)
                .toList();
            List<RunSummary> result = new ArrayList<>();
            for (Path p : jsonFiles) {
                try {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> record = json.readValue(p.toFile(), Map.class);
                    int seq = (int) record.getOrDefault("sequence", 0);
                    String ts = (String) record.getOrDefault("timestamp", "");
                    boolean passed = Boolean.TRUE.equals(record.get("allPassed"));
                    boolean docx = Files.exists(runFilePath(packageId, seq, "docx"));
                    result.add(new RunSummary(seq, ts, passed, docx));
                } catch (Exception ignored) {}
            }
            return result;
        } catch (IOException e) { return List.of(); }
    }

    // ---- private helpers ---------------------------------------------------

    private int peekNextSequence(String packageId) throws IOException {
        Path counter = historyDir(packageId).resolve("counter.txt");
        if (!Files.exists(counter)) return 1;
        try { return Integer.parseInt(Files.readString(counter).trim()) + 1; }
        catch (NumberFormatException ignored) { return 1; }
    }

    private int commitSequence(String packageId, int seq) throws IOException {
        Path dir = historyDir(packageId);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("counter.txt"), String.valueOf(seq));
        Files.writeString(dir.resolve("latest.txt"), String.valueOf(seq));
        return seq;
    }

    private int consumeNextSequence(String packageId) throws IOException {
        return commitSequence(packageId, peekNextSequence(packageId));
    }

    private static final Pattern SEQ_PLACEHOLDER = Pattern.compile("\\{seq:(\\d+)\\}");

    static String formatSequence(String format, int seq) {
        int year = LocalDate.now().getYear();
        String result = format
            .replace("{yyyy}", String.valueOf(year))
            .replace("{yy}",   String.format("%02d", year % 100))
            .replace("{seq}",  String.valueOf(seq));
        Matcher m = SEQ_PLACEHOLDER.matcher(result);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int width = Integer.parseInt(m.group(1));
            m.appendReplacement(sb, String.format("%0" + width + "d", seq));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Converts AMOUNT/PERCENT/NUMBER string inputs to BigDecimal so the engine never sees formatted strings. */
    private static void normalizeNumericInputs(TransformLogic logic, Map<String, Object> provided) {
        for (FieldDef f : logic.getFields()) {
            if (f.isCollection()) continue;
            FieldSource src = f.getSource();
            if (src == FieldSource.FORMULA || src == FieldSource.SEQUENCE) continue;
            if (f.getType() != FieldType.AMOUNT && f.getType() != FieldType.PERCENT
                    && f.getType() != FieldType.NUMBER) continue;
            Object v = provided.get(f.getName());
            if (v instanceof String s && !s.isBlank()) {
                // Replace narrow NBSP (U+202F) and NBSP (U+00A0) with ASCII space so ValueParser handles them
                String normalized = s.replace(' ', ' ').replace(' ', ' ');
                BigDecimal bd = ValueParser.parseNumber(normalized);
                if (bd != null) provided.put(f.getName(), bd);
            }
        }
    }

    static String formatAmount(Object v, String format) {
        if (v == null) return "";
        BigDecimal bd;
        try {
            bd = (v instanceof BigDecimal b) ? b : new BigDecimal(v.toString());
        } catch (NumberFormatException e) {
            return v.toString();
        }
        // Format: "#,##0.00 DH" or null → default fr-MA
        String pattern = "#,##0.00";
        String suffix  = "";
        if (format != null && !format.isBlank()) {
            int lastSpace = format.lastIndexOf(' ');
            if (lastSpace > 0 && !Character.isDigit(format.charAt(lastSpace + 1))) {
                pattern = format.substring(0, lastSpace);
                suffix  = format.substring(lastSpace); // includes the space
            } else {
                pattern = format;
            }
        }
        DecimalFormatSymbols sym = new DecimalFormatSymbols();
        sym.setGroupingSeparator(' '); // narrow no-break space
        sym.setDecimalSeparator(',');
        return new DecimalFormat(pattern, sym).format(bd) + suffix;
    }

    private void storeFile(String packageId, int seq, String ext, byte[] bytes) throws IOException {
        Files.createDirectories(historyDir(packageId));
        Files.write(runFilePath(packageId, seq, ext), bytes);
    }

    private byte[] loadFile(String packageId, int seq, String ext) throws IOException {
        Path p = runFilePath(packageId, seq, ext);
        return Files.exists(p) ? Files.readAllBytes(p) : null;
    }

    private void storeRunRecord(String packageId, int seq,
                                Map<String, String> computed, boolean allPassed) throws IOException {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("sequence", seq);
        record.put("timestamp", LocalDateTime.now().format(TS));
        record.put("allPassed", allPassed);
        record.put("computedValues", computed);
        Files.createDirectories(historyDir(packageId));
        json.writeValue(runFilePath(packageId, seq, "json").toFile(), record);
    }

    private Path historyDir(String packageId) {
        return dataDir.resolve("client").resolve("history").resolve(packageId);
    }

    private Path runFilePath(String packageId, int seq, String ext) {
        return historyDir(packageId).resolve(String.format("run-%04d.%s", seq, ext));
    }

    private static List<CollectionRenderConfig> buildCollectionConfigs(TransformLogic logic) {
        return logic.getFields().stream()
            .filter(FieldDef::isCollection)
            .map(col -> new CollectionRenderConfig(
                col.getName(),
                col.getFields().stream().map(FieldDef::getName).toList()))
            .toList();
    }
}
