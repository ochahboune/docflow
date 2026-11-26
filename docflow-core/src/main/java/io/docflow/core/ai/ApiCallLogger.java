package io.docflow.core.ai;

/**
 * Port for persisting API call logs (implemented by the app layer).
 */
public interface ApiCallLogger {
    void log(ApiCallLog entry);
}
