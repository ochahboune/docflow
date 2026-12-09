package io.docflow.core.legacy.anonymise;

import java.util.Map;

/**
 * Result of anonymising a document: the token-substituted text and
 * the mapping from token -> original value (kept server-side only).
 */
public record AnonymisedText(
        String text,                    // anonymised text safe to send to AI
        Map<String, String> tokenMap    // TOKEN_N -> original value
) {
    /** Reverse a token value back to the original. */
    public String restore(String token) {
        return tokenMap.getOrDefault(token, token);
    }
}
