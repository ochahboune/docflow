package io.docflow.core.mapping;

import java.util.List;
import java.util.Map;

/**
 * A supplier layout mapping: per-field rules, table rules, identity rule.
 * Lifecycle state mirrors the Python prototype.
 */
public class MappingDefinition {

    public enum State {
        DRAFT,
        READY_FOR_VALIDATION,
        VALIDATED,
        NEEDS_UPDATE
    }

    private String supplierId;      // ICE or other layout key
    private String issuerName;      // expected vendor name for bypass safety
    private State state = State.DRAFT;
    private int seenCount = 0;
    private List<MappingField> fields;
    private Map<String, Object> raw; // full template map as loaded from YAML

    // constructors

    public MappingDefinition() {}

    public MappingDefinition(String supplierId, String issuerName,
                             List<MappingField> fields, Map<String, Object> raw) {
        this.supplierId = supplierId;
        this.issuerName = issuerName;
        this.fields = fields;
        this.raw = raw;
    }

    // ---- state machine -------------------------------------------------------

    public void incrementSeen() {
        seenCount++;
        if (state == State.DRAFT && seenCount >= 2) {
            state = State.READY_FOR_VALIDATION;
        }
    }

    public void autoValidateIfReady() {
        if (state == State.READY_FOR_VALIDATION) {
            state = State.VALIDATED;
        }
    }

    public boolean isValidated() { return state == State.VALIDATED; }

    // ---- getters/setters -----------------------------------------------------

    public String getSupplierId() { return supplierId; }
    public void setSupplierId(String supplierId) { this.supplierId = supplierId; }

    public String getIssuerName() { return issuerName; }
    public void setIssuerName(String issuerName) { this.issuerName = issuerName; }

    public State getState() { return state; }
    public void setState(State state) { this.state = state; }

    public int getSeenCount() { return seenCount; }
    public void setSeenCount(int seenCount) { this.seenCount = seenCount; }

    public List<MappingField> getFields() {
        return fields != null ? fields : List.of();
    }
    public void setFields(List<MappingField> fields) { this.fields = fields; }

    public Map<String, Object> getRaw() { return raw; }
    public void setRaw(Map<String, Object> raw) { this.raw = raw; }
}
