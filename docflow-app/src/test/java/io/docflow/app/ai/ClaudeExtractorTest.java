package io.docflow.app.ai;

import io.docflow.app.legacy.ai.ClaudeExtractor;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.docflow.core.legacy.ai.ApiCallLog;
import io.docflow.core.legacy.ai.ApiCallLogger;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.ProcessingPath;
import io.docflow.core.model.TransformationDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@WireMockTest(httpPort = 18444)
class ClaudeExtractorTest {

    private ClaudeExtractor extractor;
    private TransformationDefinition definition;

    private static final String VALID_CLAUDE_RESPONSE = """
        {
          "id": "msg_test",
          "type": "message",
          "role": "assistant",
          "content": [{"type": "text", "text": "{\\"data\\":{\\"vendor_ice\\":\\"123456789000001\\",\\"total\\":\\"1200.00\\"},\\"lines\\":{\\"vendor_ice\\":2,\\"total\\":5}}"}],
          "model": "claude-haiku-4-5-20251001",
          "stop_reason": "end_turn",
          "stop_sequence": null,
          "usage": {"input_tokens": 50, "output_tokens": 30}
        }
        """;

    @BeforeEach
    void setUp() {
        extractor = new ClaudeExtractor("test-key", "claude-haiku-4-5-20251001", null,
                "http://localhost:18444");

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
        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(VALID_CLAUDE_RESPONSE)));

        ExtractionResult result = extractor.extract(
            "L1: ICE Client: TOKEN_1\nL2: ICE: TOKEN_2\nL3: Date: TOKEN_3\nL4: Ref: REF-001\nL5: Total: TOKEN_4",
            definition,
            null
        );

        assertThat(result).isNotNull();
        assertThat(result.path()).isEqualTo(ProcessingPath.AI);
        assertThat(result.fields()).containsKey("vendor_ice");
        assertThat(result.fields()).containsKey("total");
        assertThat(result.fields().get("vendor_ice").lineNo()).isEqualTo(2);
        assertThat(result.fields().get("total").lineNo()).isEqualTo(5);
    }

    @Test
    void extract_throws_security_exception_on_leaked_ice() {
        // A real 15-digit number in the text should trigger the leak check
        assertThatThrownBy(() ->
            extractor.extract("ICE: 123456789000001 some text", definition, null)
        ).isInstanceOf(SecurityException.class)
         .hasMessageContaining("Leak test failed");
    }

    @Test
    void extract_calls_logger_on_success() {
        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(VALID_CLAUDE_RESPONSE)));

        ApiCallLogger mockLogger = mock(ApiCallLogger.class);
        ClaudeExtractor loggedExtractor = new ClaudeExtractor(
            "test-key", "claude-haiku-4-5-20251001", mockLogger, "http://localhost:18444");

        loggedExtractor.extract(
            "L1: ICE Client: TOKEN_1\nL2: ICE: TOKEN_2\nL5: Total: TOKEN_4",
            definition, null
        );

        ArgumentCaptor<ApiCallLog> captor = ArgumentCaptor.forClass(ApiCallLog.class);
        verify(mockLogger, times(1)).log(captor.capture());
        ApiCallLog logged = captor.getValue();
        assertThat(logged.service()).isEqualTo("claude");
        assertThat(logged.purpose()).isEqualTo("extraction");
        assertThat(logged.model()).isEqualTo("claude-haiku-4-5-20251001");
    }

    @Test
    void extract_returns_empty_on_api_error() {
        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(500)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"type\":\"api_error\",\"message\":\"Server error\"}}")));

        ExtractionResult result = extractor.extract("Safe anonymised text", definition, null);

        assertThat(result.fields()).isEmpty();
        assertThat(result.warnings()).isNotEmpty();
    }

    // C: logger must also be called when the API call fails (catch path)
    @Test
    void extract_logs_call_on_api_error() {
        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(500)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"type\":\"api_error\",\"message\":\"Server error\"}}")));

        ApiCallLogger mockLogger = mock(ApiCallLogger.class);
        ClaudeExtractor loggedExtractor = new ClaudeExtractor(
            "test-key", "claude-haiku-4-5-20251001", mockLogger, "http://localhost:18444");

        ExtractionResult result = loggedExtractor.extract("Safe anonymised text", definition, null);

        assertThat(result.fields()).isEmpty();
        ArgumentCaptor<ApiCallLog> captor = ArgumentCaptor.forClass(ApiCallLog.class);
        verify(mockLogger, times(1)).log(captor.capture());
        ApiCallLog logged = captor.getValue();
        assertThat(logged.service()).isEqualTo("claude");
        assertThat(logged.purpose()).isEqualTo("extraction");
        // Failed call has zero token counts
        assertThat(logged.promptTokens()).isEqualTo(0);
        assertThat(logged.outputTokens()).isEqualTo(0);
    }
}
