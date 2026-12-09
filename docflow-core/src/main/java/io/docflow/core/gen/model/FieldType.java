package io.docflow.core.gen.model;

import com.fasterxml.jackson.annotation.JsonCreator;

public enum FieldType {
    TEXT, PERSON_NAME, COMPANY_NAME, ID, DATE, AMOUNT, PERCENT, NUMBER,
    IBAN, ICE, IF, RC, EMAIL, PHONE, COLLECTION;

    @JsonCreator
    public static FieldType from(String s) {
        try {
            return valueOf(s.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                "Type inconnu : « " + s + " ». Valeurs autorisées : text, number, amount, date, id, collection (et autres).");
        }
    }
}
