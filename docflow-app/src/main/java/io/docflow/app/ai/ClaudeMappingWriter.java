package io.docflow.app.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.core.ai.ApiCallLog;
import io.docflow.core.ai.ApiCallLogger;
import io.docflow.core.ai.MappingWriter;
import io.docflow.core.anonymise.AnonymisedPayload;
import io.docflow.core.anonymise.AnonymisedText;
import io.docflow.core.anonymise.Anonymiser;
import io.docflow.core.anonymise.MappingAnonymiser;
import io.docflow.core.anonymise.WhitelistAnonymiser;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.mapping.MappingField;
import io.docflow.core.model.TransformationDefinition;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Generates and refines MappingDefinitions using the Anthropic Claude API.
 *
 * Safety contract: {@link #callClaude(AnonymisedPayload)} only accepts an
 * {@link AnonymisedPayload} — a type whose constructor is package-private in
 * {@code io.docflow.core.anonymise} and can only be built by
 * {@link Anonymiser#createPayload(String)}.  Passing a raw {@code String} is a
 * compile-time error.  Every code path that calls the Anthropic API must therefore
 * pass through the anonymiser's structural leak check.
 */
public class ClaudeMappingWriter implements MappingWriter {

    private static final Logger log = LoggerFactory.getLogger(ClaudeMappingWriter.class);

    private final AnthropicClient client;
    private final String defaultModel;
    private final ApiCallLogger logger;
    private final ObjectMapper mapper = new ObjectMapper();

    public ClaudeMappingWriter(String apiKey, String defaultModel, ApiCallLogger logger) {
        this(apiKey, defaultModel, logger, null);
    }

    public ClaudeMappingWriter(String apiKey, String defaultModel, ApiCallLogger logger, String baseUrl) {
        var builder = AnthropicOkHttpClient.builder().apiKey(apiKey);
        if (baseUrl != null) {
            builder.baseUrl(baseUrl);
        }
        this.client = builder.build();
        this.defaultModel = defaultModel;
        this.logger = logger;
    }

    @Override
    public MappingDefinition generate(
            List<Map<String, Object>> anonymisedExamples,
            TransformationDefinition definition) throws MappingGenerationException {

        String promptText = buildGeneratePrompt(anonymisedExamples, definition);
        AnonymisedPayload payload = safePayload(promptText);
        String responseText = callClaude(payload);
        return parseMappingResponse(responseText);
    }

    @Override
    public MappingDefinition refine(
            MappingDefinition existing,
            List<String> failingFields,
            List<Map<String, Object>> anonymisedExamples,
            TransformationDefinition definition) throws MappingGenerationException {

        String promptText = buildRefinePrompt(existing, failingFields, anonymisedExamples, definition);
        AnonymisedPayload payload = safePayload(promptText);
        String responseText = callClaude(payload);
        return parseMappingResponse(responseText);
    }

    // ---- deduceExpected -------------------------------------------------------

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> deduceExpected(List<String> sourceTexts, String resultText)
            throws MappingGenerationException {

        // Extract target field names before anonymisation so they are never tokenised
        List<String> targetFields = MappingAnonymiser.extractTargetFieldNames(resultText);
        // Strip CSV header row if present
        String dataResultText = MappingAnonymiser.stripCsvHeader(resultText);

        // Whitelist anonymiser: collect label words from ALL texts up front for consistency,
        // then anonymise each text with a shared session (same value → same token).
        List<String> allTexts = new ArrayList<>(sourceTexts);
        allTexts.add(dataResultText);
        WhitelistAnonymiser anon = new WhitelistAnonymiser(allTexts);

        List<String> anonSources = new ArrayList<>();
        for (String src : sourceTexts) {
            anonSources.add(anon.anonymise(src).text());
        }
        String anonResult = anon.anonymise(dataResultText).text();
        Map<String, String> tokenMap = anon.getTokenMap(); // TOKEN_N → original

        // Build prompt with anonymised texts
        StringBuilder promptSb = new StringBuilder();
        promptSb.append("You are comparing ")
                .append(anonSources.size() == 1 ? "a SOURCE document" : anonSources.size() + " SOURCE documents")
                .append(" and a RESULT document.\n");
        promptSb.append("The RESULT was created by extracting specific field values from the SOURCE(s).\n\n");
        promptSb.append("Your task: identify every value present in the RESULT that originated from any SOURCE.\n");
        promptSb.append("IMPORTANT: values like AMOUNT_1, DATE_2, IBAN_1, VAT_1, URL_1, TEXT_1, NUM_1 are ");
        promptSb.append("anonymisation TOKENS — keep them AS-IS in your answer.\n\n");
        if (!targetFields.isEmpty()) {
            promptSb.append("Target fields — use EXACTLY these as JSON keys (do NOT invent new names):\n");
            promptSb.append("  ").append(String.join(", ", targetFields)).append("\n\n");
        }
        promptSb.append("Return ONLY a JSON object where:\n");
        if (!targetFields.isEmpty()) {
            promptSb.append("  - keys are EXACTLY the target field names listed above\n");
        } else {
            promptSb.append("  - keys are descriptive snake_case field names (e.g. vendor_name, total_amount, invoice_date)\n");
        }
        promptSb.append("  - values are the exact tokens (e.g. AMOUNT_1) as they appear in the SOURCE\n");
        promptSb.append("  - omit a field if its value does not appear in any SOURCE\n\n");
        for (int i = 0; i < anonSources.size(); i++) {
            promptSb.append("SOURCE ").append(i + 1).append(":\n---\n")
                    .append(anonSources.get(i)).append("\n---\n\n");
        }
        promptSb.append("RESULT:\n---\n").append(anonResult).append("\n---\n\n");
        promptSb.append("Return ONLY the JSON object, no markdown, no explanation.");

        verifyNoLeakedValues(promptSb.toString(), anon);
        AnonymisedPayload payload = safePayload(promptSb.toString());
        String responseText = callClaude(payload);
        String json = extractJson(responseText);
        if (json == null) {
            throw new MappingGenerationException(
                "No JSON in deduceExpected response: " +
                responseText.substring(0, Math.min(200, responseText.length())));
        }

        Map<String, Object> tokenizedResult;
        try {
            tokenizedResult = mapper.readValue(json, Map.class);
        } catch (Exception e) {
            throw new MappingGenerationException(
                "Failed to parse deduceExpected response: " + e.getMessage(), e);
        }

        // Reverse tokens → original values so the caller gets real expected values.
        // Claude may return space-separated token sequences (e.g. "TEXT_1 TEXT_2") for
        // multi-word values. Split on space and resolve each token individually.
        Map<String, Object> resolved = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : tokenizedResult.entrySet()) {
            String valStr = String.valueOf(e.getValue());
            String original = tokenMap.get(valStr);
            if (original == null && valStr.contains(" ")) {
                StringBuilder sb = new StringBuilder();
                for (String part : valStr.split(" ")) {
                    if (sb.length() > 0) sb.append(" ");
                    sb.append(tokenMap.getOrDefault(part, part));
                }
                original = sb.toString();
            }
            resolved.put(e.getKey(), original != null ? original : valStr);
        }
        return resolved;
    }

    // ---- prompt builders -------------------------------------------------------

    private String buildGeneratePrompt(List<Map<String, Object>> examples,
                                       TransformationDefinition def) {
        var sb = new StringBuilder();
        sb.append("You are a document mapping assistant.\n");
        sb.append("Analyse the anonymised document examples below and infer extraction rules ");
        sb.append("for each field.\n\n");
        sb.append("IMPORTANT: values like AMOUNT_1, DATE_2, IBAN_1, VAT_1, URL_1, TEXT_1, NUM_1 are ");
        sb.append("anonymisation TOKENS — placeholders for real values. ");
        sb.append("Write anchors and valuePatterns based on the LABELS (the text near the value), ");
        sb.append("NEVER use a token name as an anchor or valuePattern.\n\n");

        appendFieldDescriptions(sb, def);
        appendExamples(sb, examples);
        appendOutputFormat(sb);
        return sb.toString();
    }

    private String buildRefinePrompt(MappingDefinition existing,
                                     List<String> failingFields,
                                     List<Map<String, Object>> examples,
                                     TransformationDefinition def) {
        var sb = new StringBuilder();
        sb.append("You are a document mapping assistant.\n");
        sb.append("The following fields are failing extraction. ");
        sb.append("Update their rules based on the examples.\n\n");

        sb.append("Failing fields: ").append(String.join(", ", failingFields)).append("\n\n");

        sb.append("Current mapping:\n");
        sb.append("  supplierId: ").append(existing.getSupplierId()).append("\n");
        sb.append("  issuerName: ").append(existing.getIssuerName()).append("\n");
        for (MappingField f : existing.getFields()) {
            sb.append("  field: ").append(f.name())
              .append(", anchor: ").append(f.anchor())
              .append(", position: ").append(f.position())
              .append("\n");
        }
        sb.append("\n");

        appendFieldDescriptions(sb, def);
        appendExamples(sb, examples);
        appendOutputFormat(sb);
        return sb.toString();
    }

    private void appendFieldDescriptions(StringBuilder sb, TransformationDefinition def) {
        sb.append("Fields to map:\n");
        var props = def.getSchemaProperties();
        var descs = def.getFieldDescriptions();
        for (var e : props.entrySet()) {
            String desc = descs.getOrDefault(e.getKey(), "");
            sb.append("  - ").append(e.getKey());
            if (!desc.isEmpty()) sb.append(": ").append(desc);
            sb.append("\n");
        }
        sb.append("\n");
    }

    private void appendExamples(StringBuilder sb, List<Map<String, Object>> examples) {
        if (examples != null && !examples.isEmpty()) {
            sb.append("Anonymised examples:\n");
            int i = 1;
            for (var ex : examples) {
                sb.append("--- Example ").append(i++).append(" ---\n");
                Object text = ex.get("text");
                Object expected = ex.get("expected");
                if (text != null) sb.append(text).append("\n");
                if (expected != null) sb.append("Expected: ").append(expected).append("\n");
            }
            sb.append("\n");
        }
    }

    private void appendOutputFormat(StringBuilder sb) {
        sb.append("valuePattern semantics (IMPORTANT):\n");
        sb.append("  - SAME_LINE: valuePattern is applied to the FULL LINE (anchor label + value together).\n");
        sb.append("    Include the anchor label in your valuePattern to be specific.\n");
        sb.append("    Example: anchor=\"Factuurnummer:\", valuePattern=\"Factuurnummer:\\\\s*(\\\\d+)\"\n");
        sb.append("    captures the invoice number from \"Factuurnummer: 993548900 IBAN …\".\n");
        sb.append("  - NEXT_LINE: valuePattern is applied to the value line (the line after the anchor).\n");
        sb.append("  - Use capture group 1 for the value. No capture group → entire match is used.\n\n");
        sb.append("Return ONLY valid JSON in this exact format (no markdown, no explanation):\n");
        sb.append("{\"supplierId\": \"...\", \"issuerName\": \"...\", \"fields\": [");
        sb.append("{\"name\": \"...\", \"anchor\": \"...\", ");
        sb.append("\"position\": \"SAME_LINE|NEXT_LINE|BLOCK\", ");
        sb.append("\"valuePattern\": \"...\", \"valueType\": \"string|number|date\", ");
        sb.append("\"required\": true|false}, ...]}\n");
    }

    // ---- API call (guarded) ---------------------------------------------------

    /**
     * Calls the Anthropic API.  Only accepts an {@link AnonymisedPayload} — this is the
     * single point of enforcement that raw strings cannot reach the API.
     */
    private String callClaude(AnonymisedPayload payload) throws MappingGenerationException {
        try {
            var response = client.messages().create(
                MessageCreateParams.builder()
                    .model(Model.of(defaultModel))
                    .maxTokens(2048)
                    .addUserMessage(payload.text())
                    .build()
            );

            String responseText = response.content().stream()
                .filter(ContentBlock::isText)
                .map(b -> b.asText().text())
                .findFirst()
                .orElse("");

            if (logger != null) {
                logger.log(new ApiCallLog(
                    "mapping",
                    "claude",
                    defaultModel,
                    payload.text(),
                    (int) response.usage().inputTokens(),
                    (int) response.usage().outputTokens(),
                    BigDecimal.ZERO,
                    Instant.now()
                ));
            }

            return responseText;
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            if (isModelRejection(msg)) {
                String detail = "Claude model '" + defaultModel + "' was rejected by the API. " +
                    "Update docflow.claude.mapping-model in application.properties. Error: " + msg;
                log.error(detail);
                throw new MappingGenerationException(detail, e);
            }
            throw new MappingGenerationException("Claude API call failed: " + msg, e);
        }
    }

    /**
     * Checks that no tokenized original value appears verbatim in the prompt.
     * After correct anonymisation, the prompt should contain only tokens and whitelisted
     * words — if an original slips through (e.g. due to tokenizer edge cases), this
     * throws before the prompt ever reaches the network.
     */
    private static void verifyNoLeakedValues(String promptText, WhitelistAnonymiser anon)
            throws MappingGenerationException {
        for (String original : anon.getTokenMap().values()) {
            if (original.length() < 4) continue;
            // Use word-boundary matching so that an original like "Thuiskopie" that is
            // a prefix of a whitelisted label "Thuiskopieheffing" is not flagged as a leak.
            java.util.regex.Pattern boundary = java.util.regex.Pattern.compile(
                "(?<![\\p{L}\\p{N}\\-])" +
                java.util.regex.Pattern.quote(original) +
                "(?![\\p{L}\\p{N}\\-])",
                java.util.regex.Pattern.UNICODE_CHARACTER_CLASS);
            if (boundary.matcher(promptText).find()) {
                throw new MappingGenerationException(
                    "Anonymisation leak detected — refusing to send prompt to Claude. " +
                    "Original value present in prompt body.");
            }
        }
    }

    /**
     * Wraps a prompt in {@link AnonymisedPayload} after the structural leak check.
     * Converts the checked exception from {@link Anonymiser#createPayload(String)} into
     * {@link MappingGenerationException} so callers stay on the declared exception surface.
     */
    private static AnonymisedPayload safePayload(String promptText) throws MappingGenerationException {
        try {
            return Anonymiser.createPayload(promptText);
        } catch (IllegalStateException e) {
            throw new MappingGenerationException(
                "Anonymisation leak detected in prompt — refusing to send to Claude: " + e.getMessage(), e);
        }
    }

    private static boolean isModelRejection(String msg) {
        if (msg == null) return false;
        String lower = msg.toLowerCase();
        return lower.contains("model") &&
            (lower.contains("not found") || lower.contains("does not exist") ||
             lower.contains("invalid model") || lower.contains("unknown model"));
    }

    // ---- response parsing ----------------------------------------------------

    @SuppressWarnings("unchecked")
    private MappingDefinition parseMappingResponse(String responseText)
            throws MappingGenerationException {

        String json = extractJson(responseText);
        if (json == null) {
            throw new MappingGenerationException(
                "No JSON found in Claude response: " +
                responseText.substring(0, Math.min(200, responseText.length())));
        }

        try {
            Map<String, Object> parsed = mapper.readValue(json, Map.class);

            String supplierId = (String) parsed.get("supplierId");
            String issuerName = (String) parsed.get("issuerName");
            List<Map<String, Object>> rawFields =
                (List<Map<String, Object>>) parsed.getOrDefault("fields", List.of());

            List<MappingField> fields = new ArrayList<>();
            for (var rf : rawFields) {
                fields.add(toMappingField(rf));
            }

            MappingDefinition def = new MappingDefinition(supplierId, issuerName, fields, null);
            def.setState(MappingDefinition.State.DRAFT);
            def.setSeenCount(0);
            validateNoTokensInRules(def);
            return def;

        } catch (MappingGenerationException e) {
            throw e;
        } catch (Exception e) {
            throw new MappingGenerationException(
                "Failed to parse Claude mapping response: " + e.getMessage(), e);
        }
    }

    private static final java.util.regex.Pattern TOKEN_PATTERN =
        java.util.regex.Pattern.compile(
            "\\b(?:AMOUNT|DATE|IBAN|VAT|URL|TEXT|NUM)_\\d+\\b");

    private void validateNoTokensInRules(MappingDefinition def) throws MappingGenerationException {
        for (MappingField f : def.getFields()) {
            if (f.anchor() != null && TOKEN_PATTERN.matcher(f.anchor()).find()) {
                throw new MappingGenerationException(
                    "Generated anchor for field '" + f.name() + "' contains an anonymisation token: "
                    + f.anchor() + " — re-generate using labels only.");
            }
            if (f.valuePattern() != null && TOKEN_PATTERN.matcher(f.valuePattern()).find()) {
                throw new MappingGenerationException(
                    "Generated valuePattern for field '" + f.name() + "' contains an anonymisation token: "
                    + f.valuePattern() + " — re-generate using labels only.");
            }
        }
    }

    private MappingField toMappingField(Map<String, Object> rf) throws MappingGenerationException {
        String name = (String) rf.get("name");
        String anchor = (String) rf.get("anchor");
        String posStr = (String) rf.get("position");
        String valuePattern = (String) rf.get("valuePattern");
        String valueType = (String) rf.get("valueType");
        Object reqObj = rf.get("required");
        boolean required = reqObj instanceof Boolean b ? b
                         : Boolean.parseBoolean(String.valueOf(reqObj));

        MappingField.PositionRule position;
        try {
            position = MappingField.PositionRule.valueOf(posStr != null ? posStr : "SAME_LINE");
        } catch (IllegalArgumentException e) {
            throw new MappingGenerationException("Unknown position rule: " + posStr);
        }

        return new MappingField(name, anchor, position, valuePattern, valueType, required);
    }

    private String extractJson(String text) {
        int start = text.indexOf('{');
        if (start < 0) return null;
        int depth = 0;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return text.substring(start, i + 1);
            }
        }
        return null;
    }
}
