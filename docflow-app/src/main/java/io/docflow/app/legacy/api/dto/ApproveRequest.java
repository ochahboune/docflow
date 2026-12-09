package io.docflow.app.legacy.api.dto;

public class ApproveRequest {
    private Boolean override;
    private String reason;

    public ApproveRequest() {}
    public ApproveRequest(Boolean override, String reason) {
        this.override = override;
        this.reason = reason;
    }

    public Boolean getOverride() { return override; }
    public void setOverride(Boolean override) { this.override = override; }

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
