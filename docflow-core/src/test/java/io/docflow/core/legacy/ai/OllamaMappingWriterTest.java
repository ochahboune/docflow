package io.docflow.core.legacy.ai;

import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.mapping.MappingField;
import io.docflow.core.model.TransformationDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.*;

@WireMockTest(httpPort = 18434)
class OllamaMappingWriterTest {

    private OllamaMappingWriter writer;
    private TransformationDefinition definition;

    // Valid Ollama-style response: outer "response" field contains the JSON string
    private static final String VALID_OLLAMA_RESPONSE = """
        {
          "model": "qwen3.5:4b",
          "response": "{\\"supplierId\\":\\"123\\",\\"issuerName\\":\\"Test\\",\\"fields\\":[{\\"name\\":\\"total\\",\\"anchor\\":\\"Total\\",\\"position\\":\\"SAME_LINE\\",\\"valuePattern\\":null,\\"valueType\\":\\"number\\",\\"required\\":true}]}",
          "done": true
        }
        """;

    @BeforeEach
    void setUp() {
        writer = new OllamaMappingWriter("http://localhost:18434", "qwen3.5:4b", null);

        definition = new TransformationDefinition();
        definition.setSchema(Map.of(
            "properties", Map.of(
                "total", Map.of("type", "number"),
                "date",  Map.of("type", "string")
            )
        ));
        definition.setFieldDescriptions(Map.of(
            "total", "Invoice total amount",
            "date",  "Invoice date"
        ));
    }

    @Test
    void generate_returns_mapping_definition() throws Exception {
        stubFor(post(urlEqualTo("/api/generate"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(VALID_OLLAMA_RESPONSE)));

        List<Map<String, Object>> examples = List.of(
            Map.of("text", "Total: 100.00", "expected", Map.of("total", "100.00"))
        );

        MappingDefinition result = writer.generate(examples, definition);

        assertThat(result).isNotNull();
        assertThat(result.getSupplierId()).isEqualTo("123");
        assertThat(result.getIssuerName()).isEqualTo("Test");
        assertThat(result.getState()).isEqualTo(MappingDefinition.State.DRAFT);
        assertThat(result.getSeenCount()).isEqualTo(0);
        assertThat(result.getFields()).hasSize(1);

        MappingField field = result.getFields().get(0);
        assertThat(field.name()).isEqualTo("total");
        assertThat(field.anchor()).isEqualTo("Total");
        assertThat(field.position()).isEqualTo(MappingField.PositionRule.SAME_LINE);
        assertThat(field.valueType()).isEqualTo("number");
        assertThat(field.required()).isTrue();
    }

    @Test
    void generate_throws_on_bad_json() {
        stubFor(post(urlEqualTo("/api/generate"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"model\":\"qwen3.5:4b\",\"response\":\"not valid json at all\",\"done\":true}")));

        List<Map<String, Object>> examples = List.of(
            Map.of("text", "Total: 100.00")
        );

        assertThatThrownBy(() -> writer.generate(examples, definition))
            .isInstanceOf(MappingWriter.MappingGenerationException.class);
    }

    @Test
    void refine_updates_failing_fields() throws Exception {
        stubFor(post(urlEqualTo("/api/generate"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(VALID_OLLAMA_RESPONSE)));

        // Build an existing mapping with a "date" field
        MappingField dateField = new MappingField(
            "date", "Date", MappingField.PositionRule.SAME_LINE, null, "string", true);
        MappingDefinition existing = new MappingDefinition(
            "123", "Test", List.of(dateField), null);

        List<Map<String, Object>> examples = List.of(
            Map.of("text", "Total: 200.00\nDate: 01/01/2024")
        );

        MappingDefinition result = writer.refine(
            existing, List.of("date"), examples, definition);

        assertThat(result).isNotNull();
        assertThat(result.getSupplierId()).isEqualTo("123");
        // The stub returns a mapping with "total" — verify we got a valid MappingDefinition back
        assertThat(result.getFields()).isNotEmpty();
        assertThat(result.getState()).isEqualTo(MappingDefinition.State.DRAFT);

        // Verify Ollama was called (WireMock verifies the request was received)
        verify(postRequestedFor(urlEqualTo("/api/generate")));
    }
}
