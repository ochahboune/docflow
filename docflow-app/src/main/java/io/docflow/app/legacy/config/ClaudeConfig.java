package io.docflow.app.legacy.config;

import io.docflow.app.legacy.ai.ClaudeExtractor;
import io.docflow.app.legacy.ai.ClaudeMappingWriter;
import io.docflow.core.legacy.ai.AiExtractor;
import io.docflow.core.legacy.ai.ApiCallLogger;
import io.docflow.core.legacy.ai.MappingWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.Nullable;

@Configuration
@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
public class ClaudeConfig {

    private static final Logger log = LoggerFactory.getLogger(ClaudeConfig.class);

    /**
     * Provides a MappingWriter bean when ANTHROPIC_API_KEY is configured.
     * Returns null (no bean) when the key is absent — MappingController guards against null.
     * Fails fast with a clear message if the configured model ID does not start with "claude-".
     */
    @Bean
    @Nullable
    public MappingWriter mappingWriter(
            @Value("${ANTHROPIC_API_KEY:}") String apiKey,
            @Value("${docflow.claude.mapping-model:claude-sonnet-4-6}") String model,
            ApiCallLogger logger) {
        if (apiKey.isBlank()) return null;
        validateModelId("docflow.claude.mapping-model", model);
        log.info("Claude mapping model: {}", model);
        return new ClaudeMappingWriter(apiKey, model, logger);
    }

    /**
     * Provides an AiExtractor bean for the AI-path document extraction.
     * Returns null when ANTHROPIC_API_KEY is absent.
     * Fails fast with a clear message if the configured model ID does not start with "claude-".
     */
    @Bean
    @Nullable
    public AiExtractor aiExtractor(
            @Value("${ANTHROPIC_API_KEY:}") String apiKey,
            @Value("${docflow.claude.extraction-model:claude-haiku-4-5-20251001}") String model,
            ApiCallLogger logger) {
        if (apiKey.isBlank()) return null;
        validateModelId("docflow.claude.extraction-model", model);
        log.info("Claude extraction model: {}", model);
        return new ClaudeExtractor(apiKey, model, logger);
    }

    /**
     * Validates that the model ID follows the required format.
     * Throws at bean-creation time (Spring context startup) so misconfiguration is
     * caught immediately rather than on first real API call.
     */
    private static void validateModelId(String property, String modelId) {
        if (modelId == null || modelId.isBlank() || !modelId.startsWith("claude-")) {
            throw new IllegalStateException(
                "Invalid " + property + ": '" + modelId + "'. " +
                "Claude model IDs must start with 'claude-' " +
                "(e.g. 'claude-sonnet-4-6', 'claude-haiku-4-5-20251001'). " +
                "Check application.properties or the DOCFLOW_CLAUDE_MAPPING_MODEL environment variable.");
        }
    }
}
