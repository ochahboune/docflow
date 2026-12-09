package io.docflow.core.legacy.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.mapping.MappingField;
import io.docflow.core.model.TransformationDefinition;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Generates and refines MappingDefinitions using a local Ollama model.
 *
 * Safety: anonymised examples only; never called with real values.
 */
public class OllamaMappingWriter implements MappingWriter {

    private final String baseUrl;
    private final String defaultModel;
    private final ApiCallLogger logger;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http;

    public OllamaMappingWriter(String baseUrl, String defaultModel, ApiCallLogger logger) {
        this.baseUrl = baseUrl != null ? baseUrl : "http://localhost:11434";
        this.defaultModel = defaultModel != null ? defaultModel : "qwen3.5:4b";
        this.logger = logger;
        this.http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    }

    @Override
    public MappingDefinition generate(
            List<Map<String, Object>> anonymisedExamples,
            TransformationDefinition definition) throws MappingGenerationException {

        String prompt = buildGeneratePrompt(anonymisedExamples, definition);
        String responseText = callOllama(defaultModel, prompt);
        return parseMappingResponse(responseText, prompt);
    }

    @Override
    public MappingDefinition refine(
            MappingDefinition existing,
            List<String> failingFields,
            List<Map<String, Object>> anonymisedExamples,
            TransformationDefinition definition) throws MappingGenerationException {

        String prompt = buildRefinePrompt(existing, failingFields, anonymisedExamples, definition);
        String responseText = callOllama(defaultModel, prompt);
        return parseMappingResponse(responseText, prompt);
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

    // ---- HTTP call ----------------------------------------------------------

    private String callOllama(String model, String prompt) throws MappingGenerationException {
        try {
            var body = Map.of(
                "model",   model,
                "prompt",  prompt,
                "stream",  false,
                "options", Map.of("temperature", 0)
            );

            String jsonBody = mapper.writeValueAsString(body);
            var request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/generate"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .timeout(Duration.ofMinutes(5))
                .build();

            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new MappingGenerationException(
                    "Ollama returned HTTP " + response.statusCode());
            }

            @SuppressWarnings("unchecked")
            Map<String, Object> responseMap = mapper.readValue(response.body(), Map.class);
            Object resp = responseMap.get("response");
            String responseText = resp != null ? resp.toString() : "";

            if (logger != null) {
                logger.log(new ApiCallLog(
                    "mapping",
                    "ollama",
                    model,
                    prompt,
                    0, 0,
                    BigDecimal.ZERO,
                    Instant.now()
                ));
            }

            return responseText;
        } catch (MappingGenerationException e) {
            throw e;
        } catch (Exception e) {
            throw new MappingGenerationException("Ollama call failed: " + e.getMessage(), e);
        }
    }

    // ---- response parsing ---------------------------------------------------

    @SuppressWarnings("unchecked")
    private MappingDefinition parseMappingResponse(String responseText, String prompt)
            throws MappingGenerationException {

        String json = extractJson(responseText);
        if (json == null) {
            throw new MappingGenerationException(
                "No JSON found in Ollama response: " +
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
                "Failed to parse Ollama mapping response: " + e.getMessage(), e);
        }
    }

    private MappingField toMappingField(Map<String, Object> rf) throws MappingGenerationException {
        String name = (String) rf.get("name");
        String anchor = (String) rf.get("anchor");
        String posStr = (String) rf.get("position");
        String valuePattern = (String) rf.get("valuePattern");
        String valueType = (String) rf.get("valueType");
        Object reqObj = rf.get("required");
        boolean required = reqObj instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(reqObj));

        MappingField.PositionRule position;
        try {
            position = MappingField.PositionRule.valueOf(posStr != null ? posStr : "SAME_LINE");
        } catch (IllegalArgumentException e) {
            throw new MappingGenerationException("Unknown position rule: " + posStr);
        }

        return new MappingField(name, anchor, position, valuePattern, valueType, required);
    }

    @Override
    public java.util.Map<String, Object> deduceExpected(java.util.List<String> sourceTexts, String resultText)
            throws MappingGenerationException {
        throw new MappingGenerationException("deduceExpected not implemented for Ollama");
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
