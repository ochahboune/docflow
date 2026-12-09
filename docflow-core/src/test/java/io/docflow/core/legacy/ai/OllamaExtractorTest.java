package io.docflow.core.legacy.ai;

import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.ProcessingPath;
import io.docflow.core.model.TransformationDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

@WireMockTest(httpPort = 18435)
class OllamaExtractorTest {

    private OllamaExtractor extractor;
    private TransformationDefinition definition;

    // Response: outer "response" contains the extraction JSON
    private static final String VALID_RESPONSE = """
        {
          "model": "qwen3.5:4b",
          "response": "{\\"data\\":{\\"vendor_ice\\":\\"123456789000001\\",\\"total\\":\\"1200.00\\"},\\"lines\\":{\\"vendor_ice\\":2,\\"total\\":5}}",
          "done": true
        }
        """;

    @BeforeEach
    void setUp() {
        extractor = new OllamaExtractor("http://localhost:18435", "qwen3.5:4b", null);

        definition = new TransformationDefinition();
        definition.setSchema(Map.of(
            "properties", Map.of(
                "vendor_ice", Map.of("type", "string"),
                "total",      Map.of("type", "number")
            )
        ));
        definition.setFieldDescriptions(Map.of(
            "vendor_ice", "Vendor ICE (15 digits)",
            "total",      "Invoice total"
        ));
    }

    @Test
    void extract_returns_extraction_result_with_line_evidence() {
        stubFor(post(urlEqualTo("/api/generate"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(VALID_RESPONSE)));

        // Use anonymised text (tokens, not real values) — AR1: leak check must not fire
        ExtractionResult result = extractor.extract(
            "L1: ICE Client: ID_1\nL2: ICE: ID_2\nL3: Date: DATE_1\nL4: Ref: INV-001\nL5: Total: AMOUNT_1",
            definition,
            null
        );

        assertThat(result).isNotNull();
        assertThat(result.path()).isEqualTo(ProcessingPath.AI);
        assertThat(result.fields()).containsKey("vendor_ice");
        assertThat(result.fields()).containsKey("total");

        // Line evidence populated
        assertThat(result.fields().get("vendor_ice").lineNo()).isEqualTo(2);
        assertThat(result.fields().get("total").lineNo()).isEqualTo(5);

        verify(postRequestedFor(urlEqualTo("/api/generate")));
    }

    @Test
    void extract_returns_empty_on_bad_json_response() {
        stubFor(post(urlEqualTo("/api/generate"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"model\":\"qwen3.5:4b\",\"response\":\"not json at all\",\"done\":true}")));

        ExtractionResult result = extractor.extract("any text", definition, null);

        // Bad JSON → returns empty extraction with warning (not an exception)
        assertThat(result).isNotNull();
        assertThat(result.path()).isEqualTo(ProcessingPath.AI);
        assertThat(result.fields()).isEmpty();
        assertThat(result.warnings()).isNotEmpty();
    }

    @Test
    void extract_returns_empty_on_http_error() {
        stubFor(post(urlEqualTo("/api/generate"))
            .willReturn(aResponse().withStatus(500)));

        ExtractionResult result = extractor.extract("any text", definition, null);

        assertThat(result).isNotNull();
        assertThat(result.fields()).isEmpty();
        assertThat(result.warnings()).isNotEmpty();
    }
}
