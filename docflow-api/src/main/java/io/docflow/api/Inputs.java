package io.docflow.api;

import java.util.Map;

/**
 * Client-provided inputs for a single generation (Saisie fields).
 * Immutable; the mapping reads values by name.
 */
public record Inputs(Map<String, String> values) {

    public static Inputs empty() { return new Inputs(Map.of()); }
    public static Inputs of(Map<String, String> m) { return new Inputs(Map.copyOf(m)); }

    public String get(String name) { return values.get(name); }
    public String getOrDefault(String name, String def) { return values.getOrDefault(name, def); }
}
