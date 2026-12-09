package io.docflow.core.gen.model;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class CheckDef {
    private String type;
    private final Map<String, Object> params = new LinkedHashMap<>();

    public String type() { return type; }
    public void setType(String t) { this.type = t; }

    @JsonAnySetter
    public void setParam(String key, Object val) { params.put(key, val); }

    public Object param(String key) { return params.get(key); }

    @SuppressWarnings("unchecked")
    public List<Object> paramList(String key) {
        Object v = params.get(key);
        return v instanceof List ? (List<Object>) v : List.of();
    }
}
