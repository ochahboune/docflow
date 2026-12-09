package io.docflow.app.legacy.api.dto;

import java.util.Map;

public class RecordPatchRequest {

    private Map<String, String> corrections;

    public RecordPatchRequest() {}

    public Map<String, String> getCorrections() { return corrections; }
    public void setCorrections(Map<String, String> corrections) { this.corrections = corrections; }
}
