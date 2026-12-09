package io.docflow.core.legacy.ai;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Record of one outside API call. All payloads must be anonymised before logging.
 */
public record ApiCallLog(
        String purpose,
        String service,       // "claude" | "ollama"
        String model,
        String anonymisedPayload,
        int promptTokens,
        int outputTokens,
        BigDecimal costUsd,
        Instant calledAt
) {}
