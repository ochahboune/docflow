package io.docflow.core.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/**
 * Transformation definition loaded from YAML.
 * Mirrors the Python template structure.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class TransformationDefinition {

    private String name;
    private String description;
    private Map<String, Object> schema;         // JSON schema (properties, required)
    private List<Map<String, Object>> rules;    // sum, list_sum, pattern, etc.
    private List<Map<String, Object>> shots;    // few-shot examples for AI
    private List<String> dateFields;
    private String dateFormat;
    private String reviewPolicy;                // "review" | "auto"
    private String layoutField;                 // field used for layout identity
    private List<String> confusablePairs;       // field pairs that must be distinct
    private Map<String, String> fieldDescriptions;

    // --- getters/setters ---

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public Map<String, Object> getSchema() { return schema; }
    public void setSchema(Map<String, Object> schema) { this.schema = schema; }

    public List<Map<String, Object>> getRules() {
        return rules != null ? rules : List.of();
    }
    public void setRules(List<Map<String, Object>> rules) { this.rules = rules; }

    public List<Map<String, Object>> getShots() {
        return shots != null ? shots : List.of();
    }
    public void setShots(List<Map<String, Object>> shots) { this.shots = shots; }

    public List<String> getDateFields() {
        return dateFields != null ? dateFields : List.of();
    }
    public void setDateFields(List<String> dateFields) { this.dateFields = dateFields; }

    public String getDateFormat() { return dateFormat != null ? dateFormat : "dd/MM/yyyy"; }
    public void setDateFormat(String dateFormat) { this.dateFormat = dateFormat; }

    public String getReviewPolicy() { return reviewPolicy != null ? reviewPolicy : "review"; }
    public void setReviewPolicy(String reviewPolicy) { this.reviewPolicy = reviewPolicy; }

    public String getLayoutField() { return layoutField; }
    public void setLayoutField(String layoutField) { this.layoutField = layoutField; }

    public List<String> getConfusablePairs() {
        return confusablePairs != null ? confusablePairs : List.of();
    }
    public void setConfusablePairs(List<String> confusablePairs) {
        this.confusablePairs = confusablePairs;
    }

    public Map<String, String> getFieldDescriptions() {
        return fieldDescriptions != null ? fieldDescriptions : Map.of();
    }
    public void setFieldDescriptions(Map<String, String> fieldDescriptions) {
        this.fieldDescriptions = fieldDescriptions;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> getSchemaProperties() {
        if (schema == null) return Map.of();
        Object props = schema.get("properties");
        if (props instanceof Map<?,?> m) return (Map<String, Object>) m;
        return Map.of();
    }
}
