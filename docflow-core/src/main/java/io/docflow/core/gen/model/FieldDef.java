package io.docflow.core.gen.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public class FieldDef {
    private String name;
    private FieldType type;
    private FieldSource source;
    private String formula;
    @JsonProperty("default")
    private String defaultValue;
    private String format;
    private String label;
    private List<FieldDef> fields;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public FieldType getType() { return type; }
    public void setType(FieldType type) { this.type = type; }
    public FieldSource getSource() { return source; }
    public void setSource(FieldSource source) { this.source = source; }
    public String getFormula() { return formula; }
    public void setFormula(String formula) { this.formula = formula; }
    public String getDefaultValue() { return defaultValue; }
    public void setDefaultValue(String defaultValue) { this.defaultValue = defaultValue; }
    public String getFormat() { return format; }
    public void setFormat(String format) { this.format = format; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public List<FieldDef> getFields() { return fields != null ? fields : List.of(); }
    public void setFields(List<FieldDef> fields) { this.fields = fields; }
    public boolean isCollection() { return type == FieldType.COLLECTION; }
}
