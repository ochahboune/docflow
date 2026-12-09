package io.docflow.core.gen.model;

import com.fasterxml.jackson.annotation.JsonCreator;

public enum FieldSource {
    FROM_A, INPUT, FORMULA, SEQUENCE;

    @JsonCreator
    public static FieldSource from(String s) {
        try {
            return valueOf(s.toUpperCase().replace("-", "_"));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                "Source inconnue : « " + s + " ». Valeurs autorisées : from_a, input, formula, sequence.");
        }
    }
}
