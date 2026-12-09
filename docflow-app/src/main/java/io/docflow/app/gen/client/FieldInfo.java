package io.docflow.app.gen.client;

public record FieldInfo(
    String name,
    String typeName,
    String source,
    String defaultValue,
    String label
) {
    public String hint() {
        if ("from_a".equals(source)) return "à saisir ou déposer un document A";
        return switch (typeName) {
            case "number"  -> "ex : 19";
            case "amount"  -> "ex : 1 500,00";
            case "date"    -> "ex : 2026-01-31";
            case "id"      -> "ex : FAC-2026-001";
            case "percent" -> "ex : 20";
            default        -> "";
        };
    }
}
