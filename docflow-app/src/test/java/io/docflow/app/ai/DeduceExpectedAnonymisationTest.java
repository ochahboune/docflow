package io.docflow.app.ai;

import io.docflow.app.legacy.ai.ClaudeMappingWriter;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * R2: deduceExpected() must anonymise source/result texts before sending to Claude.
 * Real identifiers (IBAN, URL) must not appear in the outgoing request body.
 */
@WireMockTest(httpPort = 18444)
class DeduceExpectedAnonymisationTest {

    private ClaudeMappingWriter writer;

    // Claude response returning token names as expected values
    private static final String TOKEN_RESPONSE = """
        {
          "id":"msg_t","type":"message","role":"assistant",
          "content":[{"type":"text","text":"{\\"website\\":\\"URL_1\\",\\"iban\\":\\"IBAN_1\\"}"}],
          "model":"claude-haiku-4-5-20251001","stop_reason":"end_turn","stop_sequence":null,
          "usage":{"input_tokens":80,"output_tokens":20}
        }
        """;

    @BeforeEach
    void setUp() {
        writer = new ClaudeMappingWriter("test-key", "claude-haiku-4-5-20251001", null,
            "http://localhost:18444");
    }

    // Issue 2b/4 — Claude may return "TEXT_1 TEXT_2" (space-separated tokens) for a
    // multi-word value like "Coolblue B.V.". The resolver must split on space and look
    // up each part individually, then rejoin.
    @Test
    void deduceExpected_multiword_token_resolves_to_original_value() throws Exception {
        String claudeResponse = """
            {
              "id":"msg_t","type":"message","role":"assistant",
              "content":[{"type":"text","text":"{\\"leverancier\\":\\"TEXT_1 TEXT_2\\"}"}],
              "model":"claude-haiku-4-5-20251001","stop_reason":"end_turn","stop_sequence":null,
              "usage":{"input_tokens":80,"output_tokens":20}
            }
            """;

        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(claudeResponse)));

        // "Coolblue" → TEXT_1, "B.V." → TEXT_2 in source; Claude returns "TEXT_1 TEXT_2"
        String sourceText = "Leverancier: Coolblue B.V.\nBedrag: 100,00";
        String resultText = "leverancier: Coolblue B.V.";

        Map<String, Object> result = writer.deduceExpected(List.of(sourceText), resultText);

        // "TEXT_1 TEXT_2" must resolve back to "Coolblue B.V.", not remain as tokens
        assertThat(String.valueOf(result.get("leverancier")))
            .as("space-separated tokens 'TEXT_1 TEXT_2' must resolve to 'Coolblue B.V.'")
            .isEqualTo("Coolblue B.V.");
    }

    @Test
    void deduceExpected_does_not_send_raw_iban_or_url() throws Exception {
        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(TOKEN_RESPONSE)));

        // Source and result contain sensitive identifiers
        String sourceText =
            "Leverancier info:\n" +
            "Website: www.tabletcenter.nl\n" +
            "IBAN: NL50INGB0001234567\n";
        String resultText =
            "website www.tabletcenter.nl\n" +
            "iban NL50INGB0001234567\n";

        Map<String, Object> result = writer.deduceExpected(List.of(sourceText), resultText);

        // No raw sensitive data must reach the API
        verify(postRequestedFor(urlEqualTo("/v1/messages"))
            .withRequestBody(notMatching(".*tabletcenter\\.nl.*")));
        verify(postRequestedFor(urlEqualTo("/v1/messages"))
            .withRequestBody(notMatching(".*NL50INGB.*")));

        // The returned map has REAL values (tokens reversed to originals)
        assertThat(result).containsKey("website");
        assertThat(String.valueOf(result.get("website"))).contains("tabletcenter");
        assertThat(result).containsKey("iban");
        assertThat(String.valueOf(result.get("iban"))).contains("NL50");
    }
}
