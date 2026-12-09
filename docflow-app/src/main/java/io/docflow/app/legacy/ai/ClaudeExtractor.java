package io.docflow.app.legacy.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.core.legacy.ai.AiExtractor;
import io.docflow.core.legacy.ai.ApiCallLog;
import io.docflow.core.legacy.ai.ApiCallLogger;
import io.docflow.core.legacy.anonymise.Anonymiser;
import io.docflow.core.model.*;
import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.util.*;

/**
 * Extracts field values using the Claude API (Anthropic).
 * Cloud policy must be "claude" for this to be used.
 * Safety: anonymised text only; leak test blocks any call with real values.
 */
public class ClaudeExtractor implements AiExtractor {

    private final AnthropicClient client;
    private final String defaultModel;
    private final ApiCallLogger logger;
    private final ObjectMapper mapper = new ObjectMapper();

    public ClaudeExtractor(String apiKey, String defaultModel, ApiCallLogger logger) {
        this(apiKey, defaultModel, logger, null);
    }

    public ClaudeExtractor(String apiKey, String defaultModel, ApiCallLogger logger, String baseUrl) {
        var builder = AnthropicOkHttpClient.builder().apiKey(apiKey);
        if (baseUrl != null) builder.baseUrl(baseUrl);
        this.client = builder.build();
        this.defaultModel = defaultModel != null ? defaultModel : "claude-haiku-4-5-20251001";
        this.logger = logger;
    }

    @Override
    public ExtractionResult extract(String anonymisedText,
                                    TransformationDefinition definition,
                                    String modelHint) {
        // Leak test: abort if any real value remains
        if (Anonymiser.hasLeak(anonymisedText, Set.of())) {
            throw new SecurityException("Leak test failed: anonymised text contains protected patterns");
        }

        String model = modelHint != null ? modelHint : defaultModel;
        String prompt = buildExtractionPrompt(anonymisedText, definition);

        try {
            var response = client.messages().create(
                MessageCreateParams.builder()
                    .model(Model.of(model))
                    .maxTokens(4096)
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
                    "extraction",
                    "claude",
                    model,
                    prompt,
                    (int) response.usage().inputTokens(),
                    (int) response.usage().outputTokens(),
                    BigDecimal.ZERO,  // cost calc handled by app layer
                    java.time.Instant.now()
                ));
            }

            return parseResponse(responseText, definition);
        } catch (SecurityException se) {
            throw se;
        } catch (Exception e) {
            if (logger != null) {
                logger.log(new ApiCallLog(
                    "extraction",
                    "claude",
                    model,
                    prompt,
                    0, 0,
                    BigDecimal.ZERO,
                    java.time.Instant.now()
                ));
            }
            return new ExtractionResult(Map.of(),
                    List.of("claude_error: " + e.getMessage()), ProcessingPath.AI);
        }
    }

    private String buildExtractionPrompt(String text, TransformationDefinition def) {
        var sb = new StringBuilder();
        sb.append("Extract fields from the document below. ");
        sb.append("Return ONLY valid JSON: {\"data\":{...},\"lines\":{...}} ");
        sb.append("where lines values are 1-based line numbers.\n\n");
        sb.append("Fields:\n");
        for (var e : def.getSchemaProperties().entrySet()) {
            String desc = def.getFieldDescriptions().getOrDefault(e.getKey(), "");
            sb.append("- ").append(e.getKey());
            if (!desc.isEmpty()) sb.append(": ").append(desc);
            sb.append("\n");
        }
        String[] lines = text.split("\n");
        sb.append("\nDocument:\n");
        for (int i = 0; i < lines.length; i++) {
            sb.append("L").append(i + 1).append(": ").append(lines[i]).append("\n");
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private ExtractionResult parseResponse(String responseText,
                                            TransformationDefinition def) {
        String json = extractJson(responseText);
        if (json == null) {
            return new ExtractionResult(Map.of(),
                    List.of("no_json_in_response"), ProcessingPath.AI);
        }
        try {
            Map<String, Object> parsed = mapper.readValue(json, Map.class);
            Map<String, Object> data   = (Map<String, Object>) parsed.getOrDefault("data", Map.of());
            Map<String, Object> linesMap = (Map<String, Object>) parsed.getOrDefault("lines", Map.of());

            Map<String, FieldValue> fields = new LinkedHashMap<>();
            for (var entry : data.entrySet()) {
                String name   = entry.getKey();
                Object rawVal = entry.getValue();
                int lineNo = 0;
                Object ln = linesMap.get(name);
                if (ln instanceof Number n) lineNo = n.intValue();
                Object coerced = coerce(rawVal, name, def);
                fields.put(name, new FieldValue(name, coerced,
                        rawVal != null ? rawVal.toString() : null, lineNo));
            }
            return new ExtractionResult(fields, List.of(), ProcessingPath.AI);
        } catch (Exception e) {
            return new ExtractionResult(Map.of(),
                    List.of("parse_error: " + e.getMessage()), ProcessingPath.AI);
        }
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

    @SuppressWarnings("unchecked")
    private Object coerce(Object raw, String fieldName, TransformationDefinition def) {
        if (raw == null) return null;
        Map<String, Object> props = def.getSchemaProperties();
        Object propDef = props.get(fieldName);
        if (propDef instanceof Map<?, ?> pm) {
            String type = (String) ((Map<?, ?>) pm).get("type");
            if ("number".equals(type)) {
                BigDecimal bd = ValueParser.parseNumber(raw);
                return bd != null ? bd : raw;
            }
            if ("string".equals(type) && def.getDateFields().contains(fieldName)) {
                String norm = ValueParser.normalizeDate(raw.toString());
                return norm != null ? norm : raw.toString();
            }
        }
        return raw;
    }
}
