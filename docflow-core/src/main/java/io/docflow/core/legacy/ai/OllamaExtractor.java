package io.docflow.core.legacy.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.core.legacy.anonymise.Anonymiser;
import io.docflow.core.model.*;
import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

/**
 * Extracts field values from document text using an Ollama-hosted model.
 *
 * The extraction prompt asks for {data: {...}, lines: {...}} format with 1-based
 * line numbers as evidence — matching the Python prototype behaviour.
 *
 * Safety: anonymised text only; never called with real values.
 */
public class OllamaExtractor implements AiExtractor {

    private final String baseUrl;
    private final String defaultModel;
    private final ApiCallLogger logger;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http;

    public OllamaExtractor(String baseUrl, String defaultModel, ApiCallLogger logger) {
        this.baseUrl = baseUrl != null ? baseUrl : "http://localhost:11434";
        this.defaultModel = defaultModel != null ? defaultModel : "qwen3.5:4b";
        this.logger = logger;
        this.http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    }

    @Override
    public ExtractionResult extract(String anonymisedText,
                                    TransformationDefinition definition,
                                    String modelHint) {
        // AR1 / CLAUDE.md Rule 7: never forward real values to any AI model.
        // Mirror the same guard as ClaudeExtractor.
        if (Anonymiser.hasLeak(anonymisedText, Set.of())) {
            throw new SecurityException(
                "OllamaExtractor: leaked PII/ICE/IBAN detected in text before API call — aborting");
        }

        String model = modelHint != null ? modelHint : defaultModel;
        String prompt = buildPrompt(anonymisedText, definition);

        try {
            String responseText = callOllama(model, prompt);
            return parseResponse(responseText, definition);
        } catch (Exception e) {
            // Return empty extraction on error — RecordBuilder will mark REVIEW
            return new ExtractionResult(Map.of(), List.of("ai_error: " + e.getMessage()),
                    ProcessingPath.AI);
        }
    }

    private String buildPrompt(String text, TransformationDefinition def) {
        var sb = new StringBuilder();
        sb.append("You are a document extraction assistant.\n");
        sb.append("Extract the following fields from the document text below.\n");
        sb.append("Return ONLY valid JSON in this exact format:\n");
        sb.append("{\"data\": {<field>: <value>,...}, \"lines\": {<field>: <1-based-line-no>,...}}\n\n");

        // Field list with descriptions
        sb.append("Fields to extract:\n");
        var props = def.getSchemaProperties();
        var descs = def.getFieldDescriptions();
        for (var e : props.entrySet()) {
            String desc = descs.getOrDefault(e.getKey(), "");
            sb.append("  ").append(e.getKey());
            if (!desc.isEmpty()) sb.append(": ").append(desc);
            sb.append("\n");
        }

        // Few-shot examples
        if (!def.getShots().isEmpty()) {
            sb.append("\nExamples:\n");
            for (var shot : def.getShots()) {
                sb.append("---\n");
                Object shotText = shot.get("text");
                Object shotOut  = shot.get("expected");
                if (shotText != null) sb.append(shotText).append("\n");
                if (shotOut  != null) sb.append("Output: ").append(shotOut).append("\n");
            }
        }

        // Number the document text lines
        String[] lines = text.split("\n");
        sb.append("\nDocument (line numbers L1..L").append(lines.length).append("):\n");
        for (int i = 0; i < lines.length; i++) {
            sb.append("L").append(i + 1).append(": ").append(lines[i]).append("\n");
        }

        sb.append("\nJSON output:");
        return sb.toString();
    }

    private String callOllama(String model, String prompt) throws Exception {
        var body = Map.of(
            "model",      model,
            "prompt",     prompt,
            "stream",     false,
            "keep_alive", "30m",
            "options",    Map.of("temperature", 0)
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
            throw new RuntimeException("Ollama returned " + response.statusCode());
        }

        var responseMap = mapper.readValue(response.body(), Map.class);
        Object resp = responseMap.get("response");
        return resp != null ? resp.toString() : "";
    }

    @SuppressWarnings("unchecked")
    private ExtractionResult parseResponse(String responseText,
                                            TransformationDefinition def) {
        // Extract JSON block from response
        String json = extractJson(responseText);
        if (json == null) {
            return new ExtractionResult(Map.of(),
                    List.of("ai_response_no_json: " + responseText.substring(0, Math.min(200, responseText.length()))),
                    ProcessingPath.AI);
        }

        try {
            Map<String, Object> parsed = mapper.readValue(json, Map.class);
            Map<String, Object> data   = (Map<String, Object>) parsed.getOrDefault("data", Map.of());
            Map<String, Object> lines  = (Map<String, Object>) parsed.getOrDefault("lines", Map.of());

            Map<String, FieldValue> fields = new LinkedHashMap<>();
            for (var entry : data.entrySet()) {
                String name = entry.getKey();
                Object rawVal = entry.getValue();
                int lineNo = 0;
                Object ln = lines.get(name);
                if (ln instanceof Number n) lineNo = n.intValue();

                Object coerced = coerce(rawVal, name, def);
                fields.put(name, new FieldValue(name, coerced,
                        rawVal != null ? rawVal.toString() : null, lineNo));
            }

            return new ExtractionResult(fields, List.of(), ProcessingPath.AI);
        } catch (Exception e) {
            return new ExtractionResult(Map.of(),
                    List.of("ai_parse_error: " + e.getMessage()), ProcessingPath.AI);
        }
    }

    private String extractJson(String text) {
        // Find outermost {...}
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

    @SuppressWarnings("unchecked")
    private Object coerce(Object raw, String fieldName, TransformationDefinition def) {
        if (raw == null) return null;
        Map<String, Object> props = def.getSchemaProperties();
        Object propDef = props.get(fieldName);
        if (propDef instanceof Map<?, ?> pm) {
            String type = (String) pm.get("type");
            if ("number".equals(type)) {
                BigDecimal bd = ValueParser.parseNumber(raw);
                return bd != null ? bd : raw;
            }
            if ("string".equals(type)) {
                // Check if it's a date field
                if (def.getDateFields().contains(fieldName)) {
                    String norm = ValueParser.normalizeDate(raw.toString());
                    return norm != null ? norm : raw.toString();
                }
                return raw.toString();
            }
        }
        return raw;
    }
}
