package io.docflow.core.gen.reader;

import io.docflow.core.gen.model.FieldSource;
import io.docflow.core.gen.model.FieldType;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class LabelExtractorTest {

    @Test
    void sameLine_extractsNumberAfterLabel() {
        List<String> lines = List.of(
            "Nombre de jours : 19",
            "Taux journalier : 3 000,00"
        );
        ReaderDef def = readerDef("jours", "Nombre de jours", ReaderWhere.SAME_LINE, FieldType.NUMBER);
        Map<String, Object> result = LabelExtractor.extract(lines, List.of(def));
        assertThat(result.get("jours")).isEqualTo(new BigDecimal("19"));
    }

    @Test
    void sameLine_cutAtTwoSpaces() {
        // Value ends at the first ≥2-space gap
        List<String> lines = List.of("Client  ACME Corp    Numéro  FAC-001");
        ReaderDef def = readerDef("client", "Client", ReaderWhere.SAME_LINE, FieldType.TEXT);
        Map<String, Object> result = LabelExtractor.extract(lines, List.of(def));
        assertThat(result.get("client")).isEqualTo("ACME Corp");
    }

    @Test
    void nextLine_extractsValueFromFollowingLine() {
        List<String> lines = List.of("Client :", "ACME Corp SARL", "Autre ligne");
        ReaderDef def = readerDef("client", "Client", ReaderWhere.NEXT_LINE, FieldType.TEXT);
        Map<String, Object> result = LabelExtractor.extract(lines, List.of(def));
        assertThat(result.get("client")).isEqualTo("ACME Corp SARL");
    }

    @Test
    void sameLine_parsesAmount() {
        List<String> lines = List.of("Montant HT  57 000,00 DH");
        ReaderDef def = readerDef("montant_ht", "Montant HT", ReaderWhere.SAME_LINE, FieldType.AMOUNT);
        Map<String, Object> result = LabelExtractor.extract(lines, List.of(def));
        assertThat(result.get("montant_ht")).isEqualTo(new BigDecimal("57000.00"));
    }

    @Test
    void missingLabel_notInResult() {
        List<String> lines = List.of("some other text");
        ReaderDef def = readerDef("jours", "Nombre de jours", ReaderWhere.SAME_LINE, FieldType.NUMBER);
        Map<String, Object> result = LabelExtractor.extract(lines, List.of(def));
        assertThat(result).doesNotContainKey("jours");
    }

    private static ReaderDef readerDef(String field, String label, ReaderWhere where, FieldType type) {
        ReaderDef d = new ReaderDef();
        d.setField(field);
        d.setLabel(label);
        d.setWhere(where);
        d.setType(type);
        d.setSource(FieldSource.FROM_A);
        return d;
    }
}
