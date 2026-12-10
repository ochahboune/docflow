package io.docflow.app.gen.atelier;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.engine.TransformEngine;
import io.docflow.core.gen.formula.FormulaNode;
import io.docflow.core.gen.formula.FormulaParser;
import io.docflow.core.gen.model.*;
import io.docflow.core.gen.pkg.*;
import io.docflow.core.gen.reader.*;
import io.docflow.core.values.ValueParser;
import org.apache.poi.xwpf.usermodel.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Service
public class AtelierService {

    private final Path workspaceDir;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private SigningService signingService; // null in tests

    // For tests: inject workspace directly (no Spring, no signing)
    public AtelierService(Path workspaceDir) {
        this.workspaceDir = workspaceDir;
        try { Files.createDirectories(workspaceDir); } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    // For tests that need a signed export: inject workspace + signingService
    public AtelierService(Path workspaceDir, SigningService signingService) {
        this(workspaceDir);
        this.signingService = signingService;
    }

    // For Spring injection
    @Autowired
    public AtelierService(@Value("${docflow.data-dir:./docflow-data}") String dataDir,
                          SigningService signingService) {
        this(Path.of(dataDir, "atelier", "workspace"));
        this.signingService = signingService;
    }

    // ---- document loading --------------------------------------------------

    /** Loads doc A as example ex-01 (creates or replaces). */
    public void loadDocumentA(byte[] bytes, String filename) throws IOException {
        Path exDir = exampleDir("ex-01");
        Files.createDirectories(exDir);
        Files.write(exDir.resolve("doc-a-name.txt"), filename.getBytes());
        Files.write(exDir.resolve("doc-a" + ext(filename)), bytes);
    }

    /** Loads the Word template (with {{placeholders}}). */
    public void loadDocumentB(byte[] bytes, String filename) throws IOException {
        Files.write(workspaceDir.resolve("doc-b-name.txt"), filename.getBytes());
        Files.write(workspaceDir.resolve("doc-b" + ext(filename)), bytes);
        Files.write(workspaceDir.resolve("template.docx"), bytes);
    }

    /** Loads the expected (filled) document B. Expected values are extracted on the fly in runTestFor()
     *  by aligning this document against template.docx using {{field}} anchors.
     *  <p>As of Phase 2, this call also materialises a copy of B as the Word template so the
     *  user doesn't have to upload a second file — the template stays in sync with what was
     *  dropped as "B attendu" until the user starts clicking values (which turn clicked text
     *  into {{field}} inside the template only, leaving B attendu untouched for comparison).</p> */
    public void loadDocumentBExpected(byte[] bytes, String filename) throws Exception {
        Files.write(workspaceDir.resolve("doc-b-expected-name.txt"), filename.getBytes());
        Files.write(workspaceDir.resolve("doc-b-expected" + ext(filename)), bytes);
        // Phase 2: if no explicit template has been uploaded yet, seed it from B attendu
        // so operators don't have to upload a second file. A pre-existing template (uploaded
        // via loadDocumentB) is left untouched — the advanced path still works. DOCX only,
        // since {{field}} placeholders can't live in a PDF.
        Path templatePath = workspaceDir.resolve("template.docx");
        if (".docx".equalsIgnoreCase(ext(filename)) && !Files.exists(templatePath)) {
            Files.write(workspaceDir.resolve("doc-b-name.txt"), filename.getBytes());
            Files.write(workspaceDir.resolve("doc-b" + ext(filename)), bytes);
            Files.write(templatePath, bytes);
        }
    }

    public String getDocumentBExpectedHtml() throws Exception {
        Path namePath = workspaceDir.resolve("doc-b-expected-name.txt");
        if (!Files.exists(namePath)) return "<p class=\"empty-doc\">Aucun document B attendu charg&eacute;.</p>";
        String name = Files.readString(namePath);
        byte[] bytes = Files.readAllBytes(workspaceDir.resolve("doc-b-expected" + ext(name)));
        return name.endsWith(".pdf") ? DocumentHtmlRenderer.renderPdf(bytes) : DocumentHtmlRenderer.renderDocx(bytes);
    }

    // ---- multi-example management ------------------------------------------

    /** Adds a new example (ex-02, ex-03, …), runs the engine, stores computed values as expected. */
    public TestReport addExample(byte[] bytes, String filename) throws Exception {
        int next = listExamplesInternal().size() + 1;
        String exName = String.format("ex-%02d", next);
        Path exDir = exampleDir(exName);
        Files.createDirectories(exDir);
        Files.write(exDir.resolve("doc-a-name.txt"), filename.getBytes());
        Files.write(exDir.resolve("doc-a" + ext(filename)), bytes);

        // Auto-compute expected values. Skip SEQUENCE + SEQUENCE-dependent fields:
        // their value is assigned at runtime and cannot be a stable expected value.
        TestReport report = runTestFor(exName);
        TransformLogic logic = TransformLogic.parse(getLogicYaml());
        Set<String> runtimeOnly = runtimeOnlyFields(logic);
        Map<String, Object> expected = new LinkedHashMap<>();
        for (FieldResult fr : report.fields()) {
            if (runtimeOnly.contains(fr.fieldName())) continue;
            if (fr.computedValue() != null) {
                Object v = fr.computedValue();
                expected.put(fr.fieldName(), v instanceof BigDecimal bd ? bd.toPlainString() : v.toString());
            }
        }
        jsonMapper.writeValue(exDir.resolve("expected.json").toFile(), expected);
        return report;
    }

    /**
     * Fields whose expected value cannot be shipped in a package: SEQUENCE fields
     * and anything whose formula depends on a SEQUENCE field (transitively).
     */
    static Set<String> runtimeOnlyFields(TransformLogic logic) {
        Set<String> seqNames = new LinkedHashSet<>();
        for (FieldDef f : logic.getFields()) {
            if (f.getSource() == FieldSource.SEQUENCE) seqNames.add(f.getName());
        }
        if (seqNames.isEmpty()) return Set.of();
        Set<String> runtime = new LinkedHashSet<>(seqNames);
        // Transitively: a formula that references any runtime-only field is also runtime-only.
        boolean changed = true;
        while (changed) {
            changed = false;
            for (FieldDef f : logic.getFields()) {
                if (f.isCollection()) continue;
                if (runtime.contains(f.getName())) continue;
                if (f.getSource() != FieldSource.FORMULA || f.getFormula() == null) continue;
                try {
                    FormulaNode node = FormulaParser.parse(f.getFormula());
                    Set<String> refs = collectFieldRefs(node);
                    for (String r : refs) {
                        if (runtime.contains(r)) { runtime.add(f.getName()); changed = true; break; }
                    }
                } catch (Exception ignored) {}
            }
        }
        return runtime;
    }

    public List<String> listExamples() { return listExamplesInternal(); }

    public void removeExample(String exName) throws IOException {
        Path exDir = exampleDir(exName);
        if (Files.exists(exDir)) deleteRecursive(exDir);
    }

    // ---- YAML editors -------------------------------------------------------

    public void updateLogicYaml(String yaml) {
        TransformLogic logic;
        try { logic = TransformLogic.parse(yaml); }
        catch (IllegalArgumentException e) { throw new AtelierException(frenchYamlError(e.getMessage()), e); }

        // Validate formula field references at save time (Point 4a)
        Set<String> knownNames = new LinkedHashSet<>();
        for (FieldDef f : logic.getFields()) {
            if (!f.isCollection()) knownNames.add(f.getName());
        }
        for (FieldDef f : logic.getFields()) {
            if (f.isCollection() || f.getSource() != FieldSource.FORMULA || f.getFormula() == null) continue;
            try {
                FormulaNode node = FormulaParser.parse(f.getFormula());
                Set<String> refs = collectFieldRefs(node);
                for (String ref : refs) {
                    if (!knownNames.contains(ref)) {
                        throw new AtelierException(
                            "Champ inconnu « " + ref + " » dans la formule de " + f.getName()
                            + " (champs connus : " + String.join(", ", knownNames) + ")");
                    }
                }
            } catch (AtelierException ae) {
                throw ae;
            } catch (Exception ignored) {
                // formula parse error — will be caught at eval time
            }
        }

        try { Files.writeString(workspaceDir.resolve("logic.yaml"), yaml); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    public void updateCustomerYaml(String yaml) {
        try { CustomerConfig.parse(yaml); }
        catch (IllegalArgumentException e) { throw new AtelierException(frenchYamlError(e.getMessage()), e); }
        try { Files.writeString(workspaceDir.resolve("customer.yaml"), yaml); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    public String getLogicYaml() {
        Path p = workspaceDir.resolve("logic.yaml");
        try { return Files.exists(p) ? Files.readString(p) : ""; } catch (IOException e) { return ""; }
    }

    public String getCustomerYaml() {
        Path p = workspaceDir.resolve("customer.yaml");
        try { return Files.exists(p) ? Files.readString(p) : ""; } catch (IOException e) { return ""; }
    }

    // ---- expected values (from B) ------------------------------------------

    public void setExpectedValue(String field, Object value) { setExpectedValue("ex-01", field, value); }

    public void setExpectedValue(String exName, String field, Object value) {
        Map<String, Object> expected = loadExpectedFor(exName);
        expected.put(field, value instanceof BigDecimal bd ? bd.toPlainString() : value.toString());
        saveExpectedFor(exName, expected);
    }

    // ---- click-to-map ------------------------------------------------------

    public ReaderDef createReaderFromClick(String fieldName, String lineText, String clickedText) {
        String label = extractLabel(lineText, clickedText);
        FieldType type = guessType(clickedText);
        ReaderDef def = new ReaderDef();
        def.setField(fieldName);
        def.setLabel(label);
        def.setWhere(ReaderWhere.SAME_LINE);
        def.setType(type);
        def.setSource(FieldSource.FROM_A);
        return def;
    }

    private String extractLabel(String lineText, String clickedText) {
        int idx = lineText.indexOf(clickedText);
        if (idx <= 0) return lineText.trim();
        return lineText.substring(0, idx).trim().replaceAll("[:\\s]+$", "").trim();
    }

    private FieldType guessType(String text) {
        text = text.trim();
        if (ValueParser.parseDate(text) != null) return FieldType.DATE;
        BigDecimal num = ValueParser.parseNumber(text);
        if (num != null) {
            if (text.contains(",") || text.contains(".") || text.contains(" ")) return FieldType.AMOUNT;
            return FieldType.NUMBER;
        }
        if (text.matches("[A-Z]{2,10}-\\d{4}-\\d{2,6}")) return FieldType.ID;
        if (text.contains("@")) return FieldType.EMAIL;
        return FieldType.TEXT;
    }

    // ---- template modification (B-side click) ------------------------------

    public void insertPlaceholderInTemplate(String fieldName, String originalText,
                                            Object expectedValue) throws Exception {
        Path templatePath = workspaceDir.resolve("template.docx");
        if (!Files.exists(templatePath)) return;
        byte[] modified = TemplateModifier.insertPlaceholder(
            Files.readAllBytes(templatePath), originalText, fieldName);
        Files.write(templatePath, modified);
        setExpectedValue(fieldName, expectedValue != null ? expectedValue : originalText);
    }

    /**
     * B-side click → full field definition with an EXPLICIT source choice.
     * Replaces {@link #defineFieldFromBClick} for Phase 2f: the UI prompts the
     * user ({@code [Document A] [Formule] [Saisie] [Numéro auto]}) and the server
     * never infers.
     *
     * <p>For each source type:</p>
     * <ul>
     *   <li>{@code from_a}: extracts the reader label from the given A line
     *       (or auto-searches ex-01 doc A for the clicked value), adds a
     *       customer.yaml reader + a FROM_A field in logic.yaml.</li>
     *   <li>{@code formula}: adds a FORMULA field with the given formula string.
     *       The value in B drives the expected-value comparison.</li>
     *   <li>{@code input}: adds an INPUT field with {@code defaultValue} = the
     *       B value (or the caller-provided default).</li>
     *   <li>{@code sequence}: adds a SEQUENCE field. If {@code format} is null,
     *       detects it from the clicked value (e.g. {@code FAC-2026-0001} →
     *       {@code FAC-{yyyy}-{seq:4}}).</li>
     * </ul>
     * In every case the template gets {@code {{fieldName}}} in place of the
     * clicked text, and the expected value is recorded unless the source is
     * SEQUENCE (runtime-only).
     */
    public ClickBResult defineField(DefineFieldRequest req) throws Exception {
        String fieldName   = req.fieldName();
        String clickedText = req.clickedValue();
        String source      = req.source() == null ? "input" : req.source();

        // Guard against empty names/values
        if (fieldName == null || fieldName.isBlank())
            throw new AtelierException("Nom du champ requis.");
        if (clickedText == null || clickedText.isBlank())
            throw new AtelierException("Valeur cliquée requise.");

        String logicYaml    = getLogicYaml();
        String customerYaml = getCustomerYaml();
        if (logicYaml.isBlank())    logicYaml    = "version: \"1\"\nname: \"\"\nfields: []\nchecks: []\n";
        if (customerYaml.isBlank()) customerYaml = "version: \"1\"\nreaders: []\ncollection_readers: []\n";

        TransformLogic logic = TransformLogic.parse(logicYaml);
        boolean exists = logic.getFields().stream().anyMatch(f -> fieldName.equals(f.getName()));

        FieldType type = inferType(req, clickedText);
        boolean fieldCreated = false;
        boolean readerCreated = false;
        String msg;

        if (!exists) {
            switch (source) {
                case "from_a" -> {
                    String docALine = req.docALineText();
                    if (docALine == null || docALine.isBlank()) docALine = findLineInDocA(clickedText);
                    if (docALine == null)
                        throw new AtelierException("Valeur « " + clickedText + " » introuvable dans A.");
                    String label = extractLabel(docALine, clickedText);
                    String readerSnippet = buildReaderSnippet(fieldName, label, type);
                    customerYaml = addReaderToCustomerYamlText(customerYaml, readerSnippet);
                    writeCustomer(customerYaml);
                    readerCreated = true;
                    String fieldSnippet = buildFieldSnippet(fieldName, type, "from_a", null, null, null);
                    logicYaml = addFieldToLogicYamlText(logicYaml, fieldSnippet);
                    msg = "Champ « " + fieldName + " » créé depuis le document A (lecteur « " + label + " »).";
                }
                case "formula" -> {
                    if (req.formula() == null || req.formula().isBlank())
                        throw new AtelierException("Formule requise.");
                    String fieldSnippet = buildFieldSnippet(fieldName, type, "formula", null, req.formula(), null);
                    logicYaml = addFieldToLogicYamlText(logicYaml, fieldSnippet);
                    msg = "Champ « " + fieldName + " » créé avec formule " + req.formula() + ".";
                }
                case "input" -> {
                    String def = req.defaultValue() != null ? req.defaultValue() : clickedText;
                    String fieldSnippet = buildFieldSnippet(fieldName, type, "input", def, null, null);
                    logicYaml = addFieldToLogicYamlText(logicYaml, fieldSnippet);
                    msg = "Champ « " + fieldName + " » créé en saisie (défaut = " + def + ").";
                }
                case "sequence" -> {
                    String fmt = req.format() != null && !req.format().isBlank()
                        ? req.format()
                        : detectSequenceFormat(clickedText);
                    String fieldSnippet = buildFieldSnippet(fieldName, FieldType.ID, "sequence", null, null, fmt);
                    logicYaml = addFieldToLogicYamlText(logicYaml, fieldSnippet);
                    msg = "Champ « " + fieldName + " » numéro auto (format " + fmt + ").";
                }
                default -> throw new AtelierException("Source inconnue : " + source);
            }
            writeLogic(logicYaml);
            fieldCreated = true;
        } else {
            msg = "Champ « " + fieldName + " » déjà défini — modèle mis à jour.";
        }

        // Insert placeholder in the template + record the expected value
        // (except SEQUENCE, whose value is runtime-only and gets stripped on export anyway).
        insertPlaceholderInTemplate(fieldName, clickedText, clickedText);

        return new ClickBResult(fieldName, source, type.name().toLowerCase(),
            fieldCreated, readerCreated, msg);
    }

    private void writeLogic(String yaml) {
        try { Files.writeString(workspaceDir.resolve("logic.yaml"), yaml); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }
    private void writeCustomer(String yaml) {
        try { Files.writeString(workspaceDir.resolve("customer.yaml"), yaml); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private FieldType inferType(DefineFieldRequest req, String clickedText) {
        if ("sequence".equals(req.source())) return FieldType.ID;
        if (req.typeHint() != null && !req.typeHint().isBlank()) {
            // Map Phase 2e expander kinds to FieldType
            FieldType mapped = switch (req.typeHint()) {
                case "amount"  -> FieldType.AMOUNT;
                case "percent" -> FieldType.PERCENT;
                case "date"    -> FieldType.DATE;
                case "id"      -> FieldType.ID;
                case "number"  -> FieldType.NUMBER;
                case "text"    -> FieldType.TEXT;
                default -> guessType(clickedText);
            };
            // Dates from clicks round-trip verbatim through the template. Only an
            // explicit FORMULA that calls next_month()/working_days() turns the string
            // back into a LocalDate, so storing them as TEXT loses nothing and preserves
            // the user's chosen format ("30/11/2026" stays as "30/11/2026").
            if (mapped == FieldType.DATE && !"formula".equals(req.source())) return FieldType.TEXT;
            return mapped;
        }
        return guessType(clickedText);
    }

    /** Detect a sequence format from a sample value.
     *  {@code FAC-2026-0001 → FAC-{yyyy}-{seq:4}}, trailing digits become {seq:N},
     *  a 4-digit year-looking number ({@code 19xx|20xx}) becomes {yyyy}. */
    static String detectSequenceFormat(String value) {
        if (value == null || value.isBlank()) return "{seq}";
        String result = value;
        Matcher trailing = Pattern.compile("(\\d+)$").matcher(result);
        if (trailing.find()) {
            String digits = trailing.group(1);
            result = result.substring(0, trailing.start(1)) + "{seq:" + digits.length() + "}";
        }
        // Replace year-like 4-digit groups (only ONCE, left-most)
        Matcher year = Pattern.compile("(19|20)\\d{2}").matcher(result);
        if (year.find()) {
            result = result.substring(0, year.start()) + "{yyyy}" + result.substring(year.end());
        }
        return result;
    }

    /**
     * B-side click → full field definition. Adds the field to logic.yaml
     * (inferring FROM_A when the value is present in doc-A, else INPUT),
     * adds a customer.yaml reader if FROM_A, inserts the {{field}} placeholder
     * in the template, and records the expected value.
     *
     * <p>If the field already exists in logic.yaml, only the placeholder +
     * expected value are updated — the YAML definitions are left untouched.</p>
     */
    public ClickBResult defineFieldFromBClick(String fieldName, String clickedText) throws Exception {
        String logicYaml    = getLogicYaml();
        String customerYaml = getCustomerYaml();
        if (logicYaml.isBlank()) logicYaml = "version: \"1\"\nname: \"\"\nfields: []\nchecks: []\n";
        if (customerYaml.isBlank()) customerYaml = "version: \"1\"\nreaders: []\ncollection_readers: []\n";

        TransformLogic logic = TransformLogic.parse(logicYaml);
        boolean exists = logic.getFields().stream()
            .anyMatch(f -> fieldName.equals(f.getName()));

        boolean fieldCreated  = false;
        boolean readerCreated = false;
        String  source = "input";
        FieldType type = guessType(clickedText);

        if (!exists) {
            // Infer source: is the clicked value present in ex-01 doc A?
            String docALine = findLineInDocA(clickedText);
            if (docALine != null) {
                source = "from_a";
                String label = extractLabel(docALine, clickedText);
                String readerSnippet = buildReaderSnippet(fieldName, label, type);
                customerYaml = addReaderToCustomerYamlText(customerYaml, readerSnippet);
                try { Files.writeString(workspaceDir.resolve("customer.yaml"), customerYaml); }
                catch (IOException e) { throw new UncheckedIOException(e); }
                readerCreated = true;

                String fieldSnippet = buildFieldSnippet(fieldName, type, "from_a", null, null);
                logicYaml = addFieldToLogicYamlText(logicYaml, fieldSnippet);
            } else {
                source = "input";
                String fieldSnippet = buildFieldSnippet(fieldName, type, "input", clickedText, null);
                logicYaml = addFieldToLogicYamlText(logicYaml, fieldSnippet);
            }
            try { Files.writeString(workspaceDir.resolve("logic.yaml"), logicYaml); }
            catch (IOException e) { throw new UncheckedIOException(e); }
            fieldCreated = true;
        } else {
            // Field already exists — reuse its source + type for the result
            for (FieldDef f : logic.getFields()) {
                if (fieldName.equals(f.getName())) {
                    source = f.getSource() != null ? f.getSource().name().toLowerCase() : "input";
                    if (f.getType() != null) type = f.getType();
                    break;
                }
            }
        }

        // Insert placeholder in template + record expected value for ex-01
        insertPlaceholderInTemplate(fieldName, clickedText, clickedText);

        String msg = fieldCreated
            ? "Champ « " + fieldName + " » créé (" + source + ") et modèle mis à jour."
            : "Champ « " + fieldName + " » déjà défini — modèle mis à jour.";
        return new ClickBResult(fieldName, source, type.name().toLowerCase(),
            fieldCreated, readerCreated, msg);
    }

    /**
     * All lines in ex-01's doc A that contain the given value. Each match
     * includes the full line text (so the UI can show the label context) and
     * the char range of the value within that line.
     */
    public List<Map<String, Object>> findMatchesInDocA(String value) {
        if (value == null || value.isBlank()) return List.of();
        String text = extractDocAText();
        if (text == null) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        int lineNo = 0;
        for (String ln : text.split("\n", -1)) {
            int idx = ln.indexOf(value);
            if (idx >= 0) {
                out.add(Map.of(
                    "line",      lineNo,
                    "lineText",  ln,
                    "start",     idx,
                    "end",       idx + value.length()
                ));
            }
            lineNo++;
        }
        return out;
    }

    /**
     * Live formula evaluation for the dialog: runs the given formula against
     * the current ex-01 extracted values (plus any defaults), returning
     * {@code {computed, matches, expected}}. "matches" uses the same numeric
     * normalisation as the test harness.
     */
    public Map<String, Object> checkFormulaAgainstEx01(String formula, String expectedValue) throws Exception {
        if (formula == null || formula.isBlank())
            throw new AtelierException("Formule vide.");
        String logicYaml = getLogicYaml();
        if (logicYaml.isBlank()) logicYaml = "version: \"1\"\nname: \"\"\nfields: []\nchecks: []\n";
        TransformLogic logic = TransformLogic.parse(logicYaml);
        CustomerConfig customer = getCustomerYaml().isBlank()
            ? new CustomerConfig()
            : CustomerConfig.parse(getCustomerYaml());
        byte[] docA = loadDocAFor("ex-01");
        Map<String, Object> provided = new LinkedHashMap<>();
        if (docA != null) {
            ReadResult rr = extractDocAFor("ex-01", docA, customer);
            provided.putAll(rr.scalars());
        }
        customer.getDefaults().forEach(provided::putIfAbsent);
        // Inject SEQUENCE previews so a formula that depends on sequence can still be evaluated.
        for (FieldDef f : logic.getFields()) {
            if (f.getSource() == FieldSource.SEQUENCE)
                provided.putIfAbsent(f.getName(), formatSeqPreview(
                    f.getFormat() != null ? f.getFormat() : "{seq}", 1));
        }
        Object computed;
        try {
            FormulaNode node = FormulaParser.parse(formula);
            computed = io.docflow.core.gen.formula.FormulaEvaluator.eval(node, provided, Map.of());
        } catch (Exception e) {
            return Map.of(
                "error",    e.getMessage(),
                "matches",  Boolean.FALSE,
                "computed", "",
                "expected", expectedValue == null ? "" : expectedValue
            );
        }
        boolean matches = expectedValue == null || valuesMatch(computed, expectedValue);
        return Map.of(
            "computed", computed instanceof BigDecimal bd ? bd.toPlainString() : String.valueOf(computed),
            "matches",  matches,
            "expected", expectedValue == null ? "" : expectedValue
        );
    }

    /** Extracts raw text from ex-01 doc A (DOCX or PDF), or null if missing. */
    private String extractDocAText() {
        byte[] docA = loadDocAFor("ex-01");
        if (docA == null) return null;
        String name = docANameFor("ex-01");
        String extL = ext(name);
        try {
            if (".pdf".equals(extL)) {
                try (var pd = org.apache.pdfbox.Loader.loadPDF(docA)) {
                    var stripper = new org.apache.pdfbox.text.PDFTextStripper();
                    stripper.setSortByPosition(true);
                    return stripper.getText(pd);
                }
            }
            try (XWPFDocument d = new XWPFDocument(new ByteArrayInputStream(docA))) {
                StringBuilder sb = new StringBuilder();
                for (var p : d.getParagraphs()) sb.append(p.getText()).append('\n');
                return sb.toString();
            }
        } catch (Exception e) { return null; }
    }

    /** Returns the full line of ex-01's doc A that contains the given text, or null. */
    private String findLineInDocA(String clickedText) {
        if (clickedText == null || clickedText.isBlank()) return null;
        byte[] docA = loadDocAFor("ex-01");
        if (docA == null) return null;
        String name = docANameFor("ex-01");
        String extL = ext(name);
        try {
            CustomerConfig empty = new CustomerConfig();
            // We only need lines for label extraction; use the extractor's own line splitting.
            // Re-use DocxExtractor/PdfExtractor by extracting raw lines via internal helper.
            String text;
            if (".pdf".equals(extL)) {
                try (var pd = org.apache.pdfbox.Loader.loadPDF(docA)) {
                    var stripper = new org.apache.pdfbox.text.PDFTextStripper();
                    stripper.setSortByPosition(true);
                    text = stripper.getText(pd);
                }
            } else {
                // DOCX or anything else — read paragraph text
                try (XWPFDocument d = new XWPFDocument(new ByteArrayInputStream(docA))) {
                    StringBuilder sb = new StringBuilder();
                    for (var p : d.getParagraphs()) sb.append(p.getText()).append('\n');
                    text = sb.toString();
                }
            }
            for (String ln : text.split("\n", -1)) {
                if (ln.contains(clickedText)) return ln;
            }
        } catch (Exception ignored) {}
        return null;
    }

    static String buildFieldSnippet(String name, FieldType type, String source,
                                    String defaultValue, String formula, String format) {
        StringBuilder s = new StringBuilder();
        s.append("  - name: ").append(name).append('\n');
        s.append("    type: ").append(type.name().toLowerCase()).append('\n');
        s.append("    source: ").append(source).append('\n');
        if (defaultValue != null) s.append("    default: \"").append(escapeYaml(defaultValue)).append("\"\n");
        if (formula != null)      s.append("    formula: '").append(formula.replace("'", "''")).append("'\n");
        if (format != null)       s.append("    format: \"").append(escapeYaml(format)).append("\"\n");
        return s.toString();
    }

    /** Backward-compat for the Phase 2 defineFieldFromBClick path. */
    static String buildFieldSnippet(String name, FieldType type, String source,
                                    String defaultValue, String formula) {
        return buildFieldSnippet(name, type, source, defaultValue, formula, null);
    }

    static String buildReaderSnippet(String fieldName, String label, FieldType type) {
        StringBuilder s = new StringBuilder();
        s.append("  - field: ").append(fieldName).append('\n');
        if (label != null && !label.isBlank())
            s.append("    label: \"").append(escapeYaml(label)).append("\"\n");
        s.append("    where: same_line\n");
        s.append("    type: ").append(type.name().toLowerCase()).append('\n');
        return s.toString();
    }

    private static String escapeYaml(String s) { return s.replace("\\", "\\\\").replace("\"", "\\\""); }

    /** Appends a field entry to the <code>fields:</code> list in the given logic.yaml text. */
    static String addFieldToLogicYamlText(String yaml, String fieldSnippet) {
        return addEntryToListText(yaml, "fields", fieldSnippet);
    }

    /** Appends a reader entry to the <code>readers:</code> list in the given customer.yaml text. */
    static String addReaderToCustomerYamlText(String yaml, String readerSnippet) {
        return addEntryToListText(yaml, "readers", readerSnippet);
    }

    /**
     * Shared logic: finds a top-level `key:` line; if it's `key: []` replaces that
     * with `key:\n<snippet>`, otherwise inserts snippet before the next top-level key.
     */
    private static String addEntryToListText(String yaml, String key, String snippet) {
        String normalized = yaml.endsWith("\n") ? yaml : yaml + "\n";
        String[] lines = normalized.split("\n", -1);
        int keyIdx = -1;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].matches("^" + key + ":.*")) { keyIdx = i; break; }
        }
        if (keyIdx < 0) {
            return normalized + key + ":\n" + snippet;
        }
        // `key: []` → make it an actual list
        if (lines[keyIdx].matches("^" + key + ":\\s*\\[\\s*\\]\\s*$")) {
            lines[keyIdx] = key + ":";
            StringBuilder out = new StringBuilder();
            for (int i = 0; i <= keyIdx; i++) out.append(lines[i]).append('\n');
            out.append(snippet);
            for (int i = keyIdx + 1; i < lines.length; i++) {
                out.append(lines[i]);
                if (i < lines.length - 1) out.append('\n');
            }
            return out.toString();
        }
        // Existing non-empty list: find next top-level key (line not starting with whitespace
        // and not blank, with letters/underscore + `:`), insert snippet before it.
        int insertIdx = lines.length;
        for (int i = keyIdx + 1; i < lines.length; i++) {
            String ln = lines[i];
            if (ln.isEmpty() || ln.startsWith(" ") || ln.startsWith("\t") || ln.startsWith("-")) continue;
            if (ln.matches("^[A-Za-z_][A-Za-z_0-9]*:.*")) { insertIdx = i; break; }
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < insertIdx; i++) out.append(lines[i]).append('\n');
        out.append(snippet);
        for (int i = insertIdx; i < lines.length; i++) {
            out.append(lines[i]);
            if (i < lines.length - 1) out.append('\n');
        }
        return out.toString();
    }

    // ---- test runners -------------------------------------------------------

    /** Runs the test for ex-01 (backward-compat single-example mode). */
    public TestReport runTest() throws Exception { return runTestFor("ex-01"); }

    /** Runs tests for all examples; returns one TestReport per example (in name order). */
    public List<TestReport> runAllTests() throws Exception {
        List<TestReport> reports = new ArrayList<>();
        for (String exName : listExamplesInternal()) {
            reports.add(runTestFor(exName));
        }
        return reports;
    }

    private TestReport runTestFor(String exName) throws Exception {
        String logicYaml    = getLogicYaml();
        String customerYaml = getCustomerYaml();
        if (logicYaml.isBlank() || customerYaml.isBlank()) {
            return new TestReport(List.of(), Map.of(), false, false);
        }

        TransformLogic logic = TransformLogic.parse(logicYaml);
        CustomerConfig customerConfig = CustomerConfig.parse(customerYaml);

        byte[] docABytes = loadDocAFor(exName);
        if (docABytes == null) return new TestReport(List.of(), Map.of(), false, false);

        ReadResult readResult = extractDocAFor(exName, docABytes, customerConfig);

        Map<String, Object> provided = new LinkedHashMap<>(readResult.scalars());
        customerConfig.getDefaults().forEach(provided::putIfAbsent);

        // Inject preview values for SEQUENCE fields (Point 2)
        int previewSeq = 1;
        for (FieldDef f : logic.getFields()) {
            if (f.getSource() == FieldSource.SEQUENCE) {
                String fmt = f.getFormat() != null ? f.getFormat() : "{seq}";
                provided.put(f.getName(), formatSeqPreview(fmt, previewSeq));
            }
        }

        TransformEngine engine;
        try { engine = TransformEngine.load(logic); }
        catch (IllegalArgumentException e) {
            return new TestReport(
                List.of(new FieldResult("_logic", "formula", null, null, false, e.getMessage())),
                readResult.scalars(), false, false);
        }

        EvalResult evalResult = engine.evaluate(provided, readResult.collections());

        // Determine expected values: template alignment takes priority over expected.json
        Map<String, Object> expected;
        byte[] templateBytes = loadTemplate();
        byte[] filledBBytes = loadDocBExpected();
        if (templateBytes != null && filledBBytes != null) {
            try {
                Map<String, Object> fromTemplate = extractExpectedFromTemplate(templateBytes, filledBBytes);
                expected = fromTemplate.isEmpty() ? loadExpectedFor(exName) : fromTemplate;
            } catch (Exception ignored) {
                expected = loadExpectedFor(exName);
            }
        } else {
            expected = loadExpectedFor(exName);
        }

        List<FieldResult> results = new ArrayList<>();
        for (FieldDef fieldDef : logic.getFields()) {
            if (fieldDef.isCollection()) continue;
            String name = fieldDef.getName();
            Object computed = evalResult.value(name);
            Object exp = expected.get(name);

            String evalError = evalResult.errors().stream()
                .filter(e -> name.equals(e.fieldName()))
                .map(EvalError::message).findFirst().orElse(null);

            boolean matched;
            String error = null;
            if (evalError != null) {
                matched = false; error = evalError;
            } else if (fieldDef.getSource() == FieldSource.SEQUENCE) {
                // Compare B value against format pattern (not exact sequence number)
                if (exp != null) {
                    String fmt = fieldDef.getFormat() != null ? fieldDef.getFormat() : "{seq}";
                    matched = matchesSequenceFormat(exp.toString(), fmt);
                    if (!matched) error = "format inattendu pour " + name;
                } else {
                    matched = true; // sequence not in B → skip
                }
            } else if (exp == null && (fieldDef.getSource() == FieldSource.FROM_A
                                    || fieldDef.getSource() == FieldSource.INPUT)) {
                matched = true; // not expected in doc B, skip
            } else if (exp == null) {
                matched = false; error = "non vérifié"; // formula result missing from B
            } else {
                matched = valuesMatch(computed, exp);
                if (!matched) {
                    error = "calculé " + plainDisplay(computed) + " / attendu " + exp;
                }
            }

            results.add(new FieldResult(
                name,
                fieldDef.getSource() != null ? fieldDef.getSource().name().toLowerCase() : "from_a",
                computed, exp, matched, error));
        }

        for (EvalError err : evalResult.errors()) {
            if (results.stream().noneMatch(r -> err.fieldName().equals(r.fieldName()))) {
                results.add(new FieldResult(err.fieldName(), "?", null, null, false, err.message()));
            }
        }

        // Bug 4: if no expected values are set at all, block export
        if (expected.isEmpty()) {
            results.add(new FieldResult("_attendu", "?", null, null, false,
                "Aucune valeur attendue définie. Chargez un document B attendu ou définissez les valeurs."));
        }

        boolean allPassed = results.stream().allMatch(FieldResult::matched);
        return new TestReport(results, readResult.scalars(), allPassed, allPassed);
    }

    // ---- document display --------------------------------------------------

    public String getDocumentAHtml() throws Exception {
        byte[] bytes = loadDocAFor("ex-01");
        if (bytes == null) return "<p class=\"empty-doc\">Aucun document A charg&eacute;.</p>";
        Path namePath = exampleDir("ex-01").resolve("doc-a-name.txt");
        String name = Files.exists(namePath) ? Files.readString(namePath) : "doc.docx";
        return name.endsWith(".pdf") ? DocumentHtmlRenderer.renderPdf(bytes) : DocumentHtmlRenderer.renderDocx(bytes);
    }

    public String getDocumentBHtml() throws Exception {
        Path namePath = workspaceDir.resolve("doc-b-name.txt");
        if (!Files.exists(namePath)) return "<p class=\"empty-doc\">Aucun document B charg&eacute;.</p>";
        String name = Files.readString(namePath);
        byte[] bytes = Files.readAllBytes(workspaceDir.resolve("doc-b" + ext(name)));
        return name.endsWith(".pdf") ? DocumentHtmlRenderer.renderPdf(bytes) : DocumentHtmlRenderer.renderDocx(bytes);
    }

    // ---- export ------------------------------------------------------------

    private static final org.slf4j.Logger log =
        org.slf4j.LoggerFactory.getLogger(AtelierService.class);

    public byte[] exportPackage() throws Exception {
        List<TestReport> reports = runAllTests();
        boolean allPassed = reports.stream().allMatch(TestReport::allPassed);
        if (!allPassed) {
            List<String> failing = reports.stream()
                .flatMap(r -> r.fields().stream().filter(f -> !f.matched()).map(FieldResult::fieldName))
                .distinct().toList();
            throw new AtelierException("Export impossible : " + failing + " ne correspondent pas.");
        }

        // Build contents. The exported expected values must match what Tester
        // validated — not whatever stale expected.json is sitting on disk from a
        // previous session. Phase 1 blocker root cause: runTestFor() PREFERS
        // template-aligned values over expected.json when template + filled B are
        // present, so tests could pass 10/10 while expected.json still held
        // mis-aligned numbers from an earlier run. The export then shipped those
        // stale values, and DfpkgReader.verifyExamples at import time replayed
        // the engine, got the right numbers, and complained they didn't match.
        //
        // Fix: re-derive expected values the same way Tester does — template
        // alignment first, expected.json only as a fall-back. Then strip
        // SEQUENCE / sequence-dependent fields (runtime-only).
        TransformLogic logic = TransformLogic.parse(getLogicYaml());
        Set<String> runtimeOnlyFields = runtimeOnlyFields(logic);
        byte[] templateDocx = null;
        Path tp = workspaceDir.resolve("template.docx");
        if (Files.exists(tp)) templateDocx = Files.readAllBytes(tp);
        byte[] filledB = loadDocBExpected();

        List<ExamplePair> examples = new ArrayList<>();
        for (String exName : listExamplesInternal()) {
            byte[] docABytes = loadDocAFor(exName);
            String docExt = docAExtFor(exName);
            Map<String, Object> expected = resolveExpectedForExport(exName, templateDocx, filledB);
            expected.keySet().removeAll(runtimeOnlyFields);
            if (docABytes != null) examples.add(new ExamplePair(exName, docABytes, docExt, expected));
        }

        DfpkgContents contents = new DfpkgContents(
            getLogicYaml(), getCustomerYaml(), templateDocx, examples);

        // Dry-run verifyExamples BEFORE signing so any mismatch surfaces at
        // export time with the actual field names — operators see the cause
        // in the atelier logs instead of a vague "corrompu" at import time.
        List<String> replayFailures = DfpkgReader.verifyExamples(contents);
        if (!replayFailures.isEmpty()) {
            String joined = String.join(" ; ", replayFailures);
            log.error("Atelier export produced a package that fails its own verifyExamples replay: {}", joined);
            throw new AtelierException("Export impossible : les exemples échouent au rejeu (" + joined + ").");
        }

        String packageName = extractNameFromLogic(getLogicYaml());
        java.security.PrivateKey pk = signingService != null ? signingService.privateKey() : null;
        String pubBase64 = signingService != null ? signingService.publicKeyBase64() : null;

        return DfpkgWriter.write(contents, packageName, "1.0.0", pk, pubBase64);
    }

    /**
     * Mirrors runTestFor's expected-value priority: template-aligned values
     * win when a template.docx + doc-b-expected are both present; otherwise
     * fall back to the on-disk expected.json. Called from exportPackage so
     * what ships in the .dfpkg matches what Tester just validated.
     */
    private Map<String, Object> resolveExpectedForExport(String exName,
            byte[] templateDocx, byte[] filledB) {
        Map<String, Object> onDisk = new LinkedHashMap<>(loadExpectedFor(exName));
        if (templateDocx == null || filledB == null) return onDisk;
        try {
            Map<String, Object> aligned = extractExpectedFromTemplate(templateDocx, filledB);
            if (!aligned.isEmpty()) return new LinkedHashMap<>(aligned);
        } catch (Exception ignored) {}
        return onDisk;
    }

    // ---- private helpers ---------------------------------------------------

    private Path exampleDir(String exName) { return workspaceDir.resolve("examples").resolve(exName); }

    private List<String> listExamplesInternal() {
        Path examplesRoot = workspaceDir.resolve("examples");
        if (!Files.exists(examplesRoot)) return List.of();
        try (Stream<Path> s = Files.list(examplesRoot)) {
            return s.filter(Files::isDirectory)
                .map(p -> p.getFileName().toString())
                .sorted()
                .toList();
        } catch (IOException e) { return List.of(); }
    }

    private byte[] loadDocAFor(String exName) {
        try {
            Path exDir = exampleDir(exName);
            Path namePath = exDir.resolve("doc-a-name.txt");
            if (!Files.exists(namePath)) return null;
            String name = Files.readString(namePath);
            Path docPath = exDir.resolve("doc-a" + ext(name));
            return Files.exists(docPath) ? Files.readAllBytes(docPath) : null;
        } catch (IOException e) { return null; }
    }

    private String docAExtFor(String exName) {
        try {
            Path namePath = exampleDir(exName).resolve("doc-a-name.txt");
            if (!Files.exists(namePath)) return "docx";
            String name = Files.readString(namePath);
            int dot = name.lastIndexOf('.');
            return dot >= 0 ? name.substring(dot + 1).toLowerCase() : "docx";
        } catch (IOException e) { return "docx"; }
    }

    private ReadResult extractDocAFor(String exName, byte[] bytes, CustomerConfig config) throws Exception {
        String e = ext(docANameFor(exName));
        return switch (e) {
            case ".docx" -> DocxExtractor.extract(bytes, config);
            case ".xlsx" -> XlsxExtractor.extract(bytes, config);
            case ".pdf"  -> PdfExtractor.extract(bytes, config);
            default      -> DocxExtractor.extract(bytes, config);
        };
    }

    private String docANameFor(String exName) {
        try {
            Path np = exampleDir(exName).resolve("doc-a-name.txt");
            return Files.exists(np) ? Files.readString(np) : "doc.docx";
        } catch (IOException e) { return "doc.docx"; }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadExpectedFor(String exName) {
        Path p = exampleDir(exName).resolve("expected.json");
        try {
            if (!Files.exists(p)) return new LinkedHashMap<>();
            return jsonMapper.readValue(p.toFile(), LinkedHashMap.class);
        } catch (IOException e) { return new LinkedHashMap<>(); }
    }

    private void saveExpectedFor(String exName, Map<String, Object> expected) {
        try {
            Path exDir = exampleDir(exName);
            Files.createDirectories(exDir);
            jsonMapper.writeValue(exDir.resolve("expected.json").toFile(), expected);
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    // ---- template-B alignment helpers -----------------------------------------

    /** Extract expected values from a filled B document by aligning with {{field}} anchors in template. */
    static Map<String, Object> extractExpectedFromTemplate(byte[] templateDocx, byte[] filledDocx) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        try (XWPFDocument tmpl  = new XWPFDocument(new ByteArrayInputStream(templateDocx));
             XWPFDocument filled = new XWPFDocument(new ByteArrayInputStream(filledDocx))) {

            List<IBodyElement> tmplElems   = tmpl.getBodyElements();
            List<IBodyElement> filledElems = filled.getBodyElements();
            int count = Math.min(tmplElems.size(), filledElems.size());

            for (int i = 0; i < count; i++) {
                IBodyElement te = tmplElems.get(i);
                IBodyElement fe = filledElems.get(i);
                if (te instanceof XWPFParagraph tp && fe instanceof XWPFParagraph fp) {
                    extractFromPair(tp.getText(), fp.getText(), result);
                } else if (te instanceof XWPFTable tt && fe instanceof XWPFTable ft) {
                    List<XWPFTableRow> tr = tt.getRows(), fr = ft.getRows();
                    int rc = Math.min(tr.size(), fr.size());
                    for (int r = 0; r < rc; r++) {
                        List<XWPFTableCell> tc = tr.get(r).getTableCells();
                        List<XWPFTableCell> fc = fr.get(r).getTableCells();
                        int cc = Math.min(tc.size(), fc.size());
                        for (int c = 0; c < cc; c++) {
                            extractFromPair(tc.get(c).getText().trim(), fc.get(c).getText().trim(), result);
                        }
                    }
                }
            }
        }
        return result;
    }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-zA-Z_][a-zA-Z0-9_]*)\\}\\}");

    private static void extractFromPair(String tmplText, String filledText, Map<String, Object> result) {
        // Normalize NBSP variants → ASCII space on both sides
        String tmpl   = tmplText.replace(' ', ' ').replace(' ', ' ');
        String filled = filledText.replace(' ', ' ').replace(' ', ' ');

        Matcher m = PLACEHOLDER.matcher(tmpl);
        List<String> names = new ArrayList<>();
        while (m.find()) names.add(m.group(1));
        if (names.isEmpty()) return;

        // Build a regex with one named group per placeholder
        StringBuilder regex = new StringBuilder("^");
        int pos = 0;
        for (String name : names) {
            String ph = "{{" + name + "}}";
            int idx = tmpl.indexOf(ph, pos);
            regex.append(Pattern.quote(tmpl.substring(pos, idx)));
            regex.append("(.+?)");
            pos = idx + ph.length();
        }
        if (pos < tmpl.length()) regex.append(Pattern.quote(tmpl.substring(pos)));
        regex.append("$");

        Matcher rm = Pattern.compile(regex.toString()).matcher(filled);
        if (rm.matches()) {
            for (int i = 0; i < names.size(); i++) result.put(names.get(i), rm.group(i + 1).trim());
        }
    }

    /** Returns true when value matches the sequence format pattern (e.g. "FAC-{yyyy}-{seq:4}"). */
    private static boolean matchesSequenceFormat(String value, String format) {
        if (value == null || format == null) return false;
        // Escape "." then substitute placeholders with digit patterns
        String regex = format.replace(".", "\\.");
        regex = regex.replace("{yyyy}", "\\d{4}");
        regex = regex.replace("{yy}",   "\\d{2}");
        regex = regex.replace("{seq}",  "\\d+");
        Matcher m = Pattern.compile("\\{seq:(\\d+)\\}").matcher(regex);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, "\\\\d{" + m.group(1) + "}");
        m.appendTail(sb);
        return value.matches(sb.toString());
    }

    private byte[] loadTemplate() {
        Path p = workspaceDir.resolve("template.docx");
        try { return Files.exists(p) ? Files.readAllBytes(p) : null; }
        catch (IOException e) { return null; }
    }

    private byte[] loadDocBExpected() {
        Path namePath = workspaceDir.resolve("doc-b-expected-name.txt");
        if (!Files.exists(namePath)) return null;
        try {
            String name = Files.readString(namePath);
            if (name.endsWith(".pdf")) return null; // PDF not supported for alignment
            Path p = workspaceDir.resolve("doc-b-expected" + ext(name));
            return Files.exists(p) ? Files.readAllBytes(p) : null;
        } catch (IOException e) { return null; }
    }

    private static String normalizeFrMA(String s) {
        if (s == null) return "";
        // Strip narrow no-break space (U+202F), no-break space (U+00A0), regular space, percent sign
        return s.replaceAll("[\\u202F\\u00A0\\s%]", "").replace(",", ".");
    }

    private boolean valuesMatch(Object computed, Object expected) {
        if (computed == null && expected == null) return true;
        if (computed == null || expected == null) return false;
        // Try numeric comparison with fr-MA normalization
        String cStr = normalizeFrMA(computed.toString());
        String eStr = normalizeFrMA(expected.toString());
        try {
            BigDecimal bdC = new BigDecimal(cStr);
            BigDecimal bdE = new BigDecimal(eStr);
            return bdC.compareTo(bdE) == 0;
        } catch (NumberFormatException ignored) {}
        // Fall back to case-insensitive string comparison
        return computed.toString().equalsIgnoreCase(expected.toString());
    }

    /** Plain display for error messages: BigDecimal → "3019,00", others → toString() */
    private static String plainDisplay(Object v) {
        if (v instanceof BigDecimal bd) {
            return bd.setScale(2, RoundingMode.HALF_UP).toPlainString().replace(".", ",");
        }
        if (v != null) {
            String s = normalizeFrMA(v.toString());
            try {
                BigDecimal bd = new BigDecimal(s);
                return bd.setScale(2, RoundingMode.HALF_UP).toPlainString().replace(".", ",");
            } catch (NumberFormatException ignored) {}
        }
        return v != null ? v.toString() : "";
    }

    /** Collect all FieldRef names from a FormulaNode tree */
    private static Set<String> collectFieldRefs(FormulaNode node) {
        return switch (node) {
            case FormulaNode.Literal l -> Set.of();
            case FormulaNode.FieldRef(var n) -> Set.of(n);
            case FormulaNode.CollectionFieldRef(var c, var f) -> Set.of(c);
            case FormulaNode.Negate(var inner) -> collectFieldRefs(inner);
            case FormulaNode.BinaryOp(var l, var op, var r) -> {
                Set<String> s = new LinkedHashSet<>(collectFieldRefs(l));
                s.addAll(collectFieldRefs(r));
                yield s;
            }
            case FormulaNode.FunctionCall(var n, var args) -> {
                Set<String> s = new LinkedHashSet<>();
                for (var a : args) s.addAll(collectFieldRefs(a));
                yield s;
            }
        };
    }

    private String ext(String filename) {
        if (filename == null) return ".docx";
        int dot = filename.lastIndexOf('.');
        return dot >= 0 ? filename.substring(dot).toLowerCase() : ".docx";
    }

    private static String frenchYamlError(String msg) {
        Matcher m = Pattern.compile("line[:\\s]+(\\d+)", Pattern.CASE_INSENSITIVE).matcher(msg);
        if (m.find()) return "Erreur YAML à la ligne " + m.group(1) + " : " + simplifyMsg(msg);
        return "YAML invalide (ligne inconnue) : " + simplifyMsg(msg);
    }

    private static String simplifyMsg(String msg) {
        int max = 150;
        return msg.length() > max ? msg.substring(0, max) + "…" : msg;
    }

    private static final java.util.regex.Pattern SEQ_PLACEHOLDER =
        java.util.regex.Pattern.compile("\\{seq:(\\d+)\\}");

    private static String formatSeqPreview(String format, int seq) {
        int year = java.time.LocalDate.now().getYear();
        String result = format
            .replace("{yyyy}", String.valueOf(year))
            .replace("{yy}",   String.format("%02d", year % 100))
            .replace("{seq}",  String.valueOf(seq));
        java.util.regex.Matcher m = SEQ_PLACEHOLDER.matcher(result);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int width = Integer.parseInt(m.group(1));
            m.appendReplacement(sb, String.format("%0" + width + "d", seq));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String extractNameFromLogic(String yaml) {
        for (String line : yaml.split("\n")) {
            String t = line.trim();
            if (t.startsWith("name:")) return t.substring(5).trim().replace("\"","").replace("'","");
        }
        return "package";
    }

    private static void deleteRecursive(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            try (Stream<Path> s = Files.list(path)) {
                for (Path child : s.toList()) deleteRecursive(child);
            }
        }
        Files.deleteIfExists(path);
    }
}
