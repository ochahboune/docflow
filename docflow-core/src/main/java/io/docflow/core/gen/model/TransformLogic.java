package io.docflow.core.gen.model;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.util.List;

public class TransformLogic {
    private String version;
    private String name;
    private List<FieldDef> fields = List.of();
    private List<CheckDef> checks = List.of();

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public List<FieldDef> getFields() { return fields != null ? fields : List.of(); }
    public void setFields(List<FieldDef> fields) { this.fields = fields; }
    public List<CheckDef> getChecks() { return checks != null ? checks : List.of(); }
    public void setChecks(List<CheckDef> checks) { this.checks = checks; }

    public static TransformLogic parse(String yaml) {
        try {
            return new ObjectMapper(new YAMLFactory())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .readValue(yaml, TransformLogic.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("YAML invalide : " + e.getMessage(), e);
        }
    }
}
