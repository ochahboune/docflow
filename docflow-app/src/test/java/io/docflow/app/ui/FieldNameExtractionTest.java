package io.docflow.app.ui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the extractFieldNames logic ported from transformation.html.
 * UI-5: field names with YAML quoted strings must not retain surrounding quotes.
 */
class FieldNameExtractionTest {

    /** Java port of the fixed extractFieldNames() JS function. */
    private List<String> extractFieldNames(String yamlDef) {
        List<String> names = new ArrayList<>();
        Pattern re = Pattern.compile("^\\s*-?\\s*name:\\s*(.+)$", Pattern.MULTILINE);
        Matcher m = re.matcher(yamlDef);
        while (m.find()) {
            String raw = m.group(1).trim();
            String stripped = raw.replaceAll("^[\"']|[\"']$", "");
            names.add(stripped);
        }
        return names;
    }

    @Test
    void unquotedFieldName_returnedAsIs() {
        String yaml = "fields:\n  - name: fournisseur\n  - name: montant";
        assertThat(extractFieldNames(yaml)).containsExactly("fournisseur", "montant");
    }

    @Test
    void doubleQuotedFieldName_stripsQuotes() {
        String yaml = "fields:\n  - name: \"fournisseur\"\n  - name: \"montant_ttc\"";
        List<String> result = extractFieldNames(yaml);
        assertThat(result).containsExactly("fournisseur", "montant_ttc");
        assertThat(result).doesNotContain("\"fournisseur\"", "\"montant_ttc\"");
    }

    @Test
    void singleQuotedFieldName_stripsQuotes() {
        String yaml = "fields:\n  - name: 'numero_facture'";
        assertThat(extractFieldNames(yaml)).containsExactly("numero_facture");
    }

    @Test
    void mixedQuoting_allStripped() {
        String yaml = "- name: \"fournisseur\"\n- name: 'date'\n- name: montant";
        assertThat(extractFieldNames(yaml)).containsExactly("fournisseur", "date", "montant");
    }
}
