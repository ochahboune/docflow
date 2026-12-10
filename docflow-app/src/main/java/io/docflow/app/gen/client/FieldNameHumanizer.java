package io.docflow.app.gen.client;

import java.util.Set;

/**
 * Turns a snake_case field name into a human-readable label when no explicit
 * label is configured — used by the client results panel so operators see
 * "Montant HT" instead of "montant_ht".
 */
public final class FieldNameHumanizer {

    private FieldNameHumanizer() {}

    /** Common abbreviations that should stay fully uppercase. */
    private static final Set<String> UPPERCASE_PARTS = Set.of(
        "ht", "ttc", "tva", "ice", "pdf", "docx", "api", "url", "id", "sku", "hs"
    );

    /** "montant_ht" → "Montant HT", "numero_facture" → "Numéro facture" style. */
    public static String humanize(String fieldName) {
        if (fieldName == null || fieldName.isBlank()) return "";
        String[] parts = fieldName.split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append(' ');
            String p = parts[i].toLowerCase();
            if (p.isEmpty()) continue;
            if (UPPERCASE_PARTS.contains(p)) sb.append(p.toUpperCase());
            else if (i == 0) sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
            else sb.append(p);
        }
        return sb.toString();
    }
}
