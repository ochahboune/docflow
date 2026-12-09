package io.docflow.app.api;

import io.docflow.app.legacy.api.MappingController;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.model.TransformationDefinition;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue 2 — Score denominator = ALL target fields of the transformation schema.
 * Fields in the schema that Claude did not deduce count as "non mappé" (failing).
 */
class ScoringDenominatorTest {

    @Test
    void unmapped_target_fields_appear_in_failing() {
        MappingController controller = new MappingController(null, null, null, null);

        // TransformationDefinition with 3 target fields
        TransformationDefinition transformDef = new TransformationDefinition();
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("field_a", Map.of("type", "string"));
        props.put("field_b", Map.of("type", "string"));
        props.put("field_c", Map.of("type", "string"));
        transformDef.setSchema(Map.of("properties", props));

        // Empty mapping (no rules), empty expected — simulates deduceExpected returning nothing
        MappingDefinition emptyMapping = new MappingDefinition(null, null, List.of(), null);
        List<Map<String, Object>> rawExamples = List.of(
            Map.of("text", "any text", "expected", Map.of())
        );

        // The 3-arg overload does not exist yet → RED (compile error)
        MappingController.ExtractionDebugResult result =
            controller.extractWithDebug(emptyMapping, rawExamples, transformDef);

        assertThat(result.failing())
            .as("all 3 unmapped target fields must be in failing")
            .containsExactlyInAnyOrder("field_a", "field_b", "field_c");
    }

    @Test
    void three_of_nine_expected_six_failing() {
        MappingController controller = new MappingController(null, null, null, null);

        // 9-field transformation schema
        Map<String, Object> props = new LinkedHashMap<>();
        for (String f : List.of("leverancier","klant","factuurnummer","klantnummer",
                                "factuurdatum","iban","exclusief_btw","btw_bedrag","totaal")) {
            props.put(f, Map.of("type", "string"));
        }
        TransformationDefinition transformDef = new TransformationDefinition();
        transformDef.setSchema(Map.of("properties", props));

        // Mapping with no rules, expected has only 3 of 9 fields
        MappingDefinition emptyMapping = new MappingDefinition(null, null, List.of(), null);
        List<Map<String, Object>> rawExamples = List.of(Map.of(
            "text", "any text",
            "expected", Map.of(
                "factuurnummer", "993548900",
                "iban",          "NL50INGB0683251309",
                "totaal",        "717.97"
            )
        ));

        MappingController.ExtractionDebugResult result =
            controller.extractWithDebug(emptyMapping, rawExamples, transformDef);

        // 3 expected fields fail extraction (no matching rules), 6 unmapped → 9 total failing
        assertThat(result.failing()).hasSize(9);
        assertThat(result.failing()).contains(
            "leverancier", "klant", "klantnummer", "factuurdatum", "exclusief_btw", "btw_bedrag");
    }
}
