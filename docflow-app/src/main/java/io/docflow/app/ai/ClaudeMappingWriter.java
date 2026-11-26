package io.docflow.app.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.core.ai.ApiCallLog;
import io.docflow.core.ai.ApiCallLogger;
import io.docflow.core.ai.MappingWriter;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.mapping.MappingField;
import io.docflow.core.model.TransformationDefinition;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Generates and refines MappingDefinitions using the Anthropic Claude API.
 *
 * Safety: anonymised examples only; never called with real values.
 */
public class ClaudeMappingWriter implements MappingWriter {

    private final AnthropicClient client;
    private final String defaultModel;
    private final ApiCallLogger logger;
    private final ObjectMapper mapper = new ObjectMapper();

    public ClaudeMappingWriter(String apiKey, String defaultModel, ApiCallLogger logger) {
        this(apiKey, defaultModel, logger, null);
    }

    ClaudeMappingWriter(String apiKey, String defaultModel, ApiCallLogger logger, String baseUrl) {
        var builder = AnthropicOkHttpClient.builder().apiKey(apiKey);
        if (baseUrl != null) {
            builder.baseUrl(baseUrl);
        }
        this.client = builder.build();
        this.defaultModel = defaultModel != null ? defaultModel : "claude-haiku-4-5-20251001";
        this.logger = logger;
    }

    @Override
    public MappingDefinition generate(
            List<Map<String, Object>> anonymisedExamples,
            TransformationDefinition definition) throws MappingGenerationException {

        String prompt = buildGeneratePrompt(anonymisedExamples, definition);
        String responseText = callClaude(prompt);
        return parseMappingResponse(responseText);
    }

    @Override
    public MappingDefinition refine(
            MappingDefinition existing,
            List<String> failingFields,
            List<Map<String, Object>> anonymisedExamples,
            TransformationDefinition definition) throws MappingGenerationException {

        String prompt = buildRefinePrompt(existing, failingFields, anonymisedExamples, definition);
        String responseText = callClaude(prompt);
        return parseMappingResponse(responseText);
    }

    // ---- prompt builders ----------------------------------------------------

    private String buildGeneratePrompt(List<Map<String, Object>> examples,
                                       TransformationDefinition def) {
        var sb = new StringBuilder();
        sb.append("You are a document mapping assistant.\n");
        sb.append("Analyse the anonymised document examples below and infer extraction rules ");
        sb.append("for each field.\n\n");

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
        sb.append("Return ONLY valid JSON in this exact format (no markdown, no explanation):\n");
        sb.append("{\"supplierId\": \"...\", \"issuerName\": \"...\", \"fields\": [");
        sb.append("{\"name\": \"...\", \"anchor\": \"...\", ");
        sb.append("\"position\": \"SAME_LINE|NEXT_LINE|BLOCK\", ");
        sb.append("\"valuePattern\": \"...\", \"valueType\": \"string|number|date\", ");
        sb.append("\"required\": true|false}, ...]}\n");
    }

    // ---- API call -----------------------------------------------------------

    private String callClaude(String prompt) throws MappingGenerationException {
        try {
            var response = client.messages().create(
                MessageCreateParams.builder()
                    .model(Model.of(defaultModel))
                    .maxTokens(2048)
                    .addUserMessage(prompt)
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
                    prompt,
                    (int) response.usage().inputTokens(),
                    (int) response.usage().outputTokens(),
                    BigDecimal.ZERO,
                    Instant.now()
                ));
            }

            return responseText;
        } catch (Exception e) {
            throw new MappingGenerationException("Claude API call failed: " + e.getMessage(), e);
        }
    }

    // ---- response parsing ---------------------------------------------------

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
            return def;

        } catch (MappingGenerationException e) {
            throw e;
        } catch (Exception e) {
            throw new MappingGenerationException(
                "Failed to parse Claude mapping response: " + e.getMessage(), e);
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
