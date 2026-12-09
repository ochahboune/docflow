package io.docflow.app.ai;

import io.docflow.app.legacy.ai.ClaudeMappingWriter;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.docflow.core.legacy.ai.MappingWriter;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.mapping.MappingField;
import io.docflow.core.model.TransformationDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.*;

@WireMockTest(httpPort = 18443)
class ClaudeMappingWriterTest {

    private ClaudeMappingWriter writer;
    private TransformationDefinition definition;

    // Valid Claude-style API response
    private static final String VALID_CLAUDE_RESPONSE = """
        {
          "id": "msg_test",
          "type": "message",
          "role": "assistant",
          "content": [{"type": "text", "text": "{\\"supplierId\\":\\"ICE123\\",\\"issuerName\\":\\"Vendor\\",\\"fields\\":[{\\"name\\":\\"total\\",\\"anchor\\":\\"Total\\",\\"position\\":\\"SAME_LINE\\",\\"valuePattern\\":null,\\"valueType\\":\\"number\\",\\"required\\":true}]}"}],
          "model": "claude-haiku-4-5-20251001",
          "stop_reason": "end_turn",
          "stop_sequence": null,
          "usage": {"input_tokens": 10, "output_tokens": 50}
        }
        """;

    @BeforeEach
    void setUp() {
        // Use package-private constructor to inject the WireMock base URL
        writer = new ClaudeMappingWriter(
            "test-key",
            "claude-haiku-4-5-20251001",
            null,
            "http://localhost:18443"
        );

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
        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(VALID_CLAUDE_RESPONSE)));

        List<Map<String, Object>> examples = List.of(
            Map.of("text", "Total: 100.00", "expected", Map.of("total", "100.00"))
        );

        MappingDefinition result = writer.generate(examples, definition);

        assertThat(result).isNotNull();
        assertThat(result.getSupplierId()).isEqualTo("ICE123");
        assertThat(result.getIssuerName()).isEqualTo("Vendor");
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
    void generate_throws_on_error_response() {
        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(500)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"type\":\"api_error\",\"message\":\"Internal server error\"}}")));

        List<Map<String, Object>> examples = List.of(
            Map.of("text", "Total: 100.00")
        );

        assertThatThrownBy(() -> writer.generate(examples, definition))
            .isInstanceOf(MappingWriter.MappingGenerationException.class);
    }

    @Test
    void refine_updates_failing_fields() throws Exception {
        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(VALID_CLAUDE_RESPONSE)));

        MappingField dateField = new MappingField(
            "date", "Date", MappingField.PositionRule.SAME_LINE, null, "string", true);
        MappingDefinition existing = new MappingDefinition(
            "ICE123", "Vendor", List.of(dateField), null);

        List<Map<String, Object>> examples = List.of(
            Map.of("text", "Total: 200.00\nDate: 01/01/2024", "expected",
                   Map.of("total", "200.00", "date", "01/01/2024"))
        );

        MappingDefinition result = writer.refine(
            existing, List.of("date"), examples, definition);

        assertThat(result).isNotNull();
        assertThat(result.getSupplierId()).isEqualTo("ICE123");
        assertThat(result.getFields()).isNotEmpty();
        assertThat(result.getState()).isEqualTo(MappingDefinition.State.DRAFT);

        verify(postRequestedFor(urlEqualTo("/v1/messages"))
            .withRequestBody(containing("date")));
    }

    // ── Item 2: static instruction text must not contain fixture values ───────

    @Test
    void generate_prompt_does_not_contain_coolblue_fixture_invoice_number() throws Exception {
        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(VALID_CLAUDE_RESPONSE)));

        List<Map<String, Object>> anonExamples = List.of(
            Map.of("text", "Factuurnummer: NUM_1 IBAN IBAN_1",
                   "expected", Map.of("factuurnummer", "NUM_1"))
        );

        writer.generate(anonExamples, definition);

        // "993548900" is the real coolblue1 invoice number; it must never appear in
        // the static instruction text that is sent to Claude.
        verify(postRequestedFor(urlEqualTo("/v1/messages"))
            .withRequestBody(notMatching(".*993548900.*")));
    }
}
