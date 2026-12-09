package io.docflow.core.legacy.ai;

/**
 * Port for persisting API call logs (implemented by the app layer).
 */
public interface ApiCallLogger {
    void log(ApiCallLog entry);
}
