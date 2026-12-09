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
 * A-1: Every outbound Claude call must have all PII removed before the HTTP layer.
 *
 * Uses a WireMock HTTP spy on port 18445 to intercept ALL messages/ calls.
 * For a coolblue-style invoice containing:
 *   company name  "Coolblue B.V."  (Phase-2 COMPANY pattern)
 *   person name   "Pino Bluebird"  (Phase-1 value-driven knownNames)
 *   street        "Sessamestreet"  (Phase-1 value-driven knownNames)
 *   BIC           "INGBNL2A"       (Phase-2 BIC pattern)
 *   serial        "SDMPP373MPP15"  (Phase-2 SERIAL pattern)
 *
 * none of these strings may appear in any outbound request body.
 */
@WireMockTest(httpPort = 18445)
class NoRawPiiInClaudeRequestTest {

    private ClaudeMappingWriter writer;

    // Claude response returning anonymisation tokens.
    // Note: exact token IDs (NAME_1 vs NAME_2) depend on knownNames sort order;
    // this test only verifies the HTTP spy assertions (no raw PII in body).
    private static final String TOKEN_RESPONSE = """
        {
          "id":"msg_spy","type":"message","role":"assistant",
          "content":[{"type":"text","text":"{\\"leverancier\\":\\"NAME_2\\",\\"iban\\":\\"IBAN_1\\"}"}],
          "model":"claude-haiku-4-5-20251001","stop_reason":"end_turn","stop_sequence":null,
          "usage":{"input_tokens":200,"output_tokens":50}
        }
        """;

    @BeforeEach
    void setUp() {
        writer = new ClaudeMappingWriter("test-key", "claude-haiku-4-5-20251001", null,
            "http://localhost:18445");
    }

    @Test
    void deduceExpected_sends_no_raw_pii_for_coolblue_style_invoice() throws Exception {
        stubFor(post(urlEqualTo("/v1/messages"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(TOKEN_RESPONSE)));

        // A coolblue-style Dutch invoice with known PII values
        String sourceText =
            "Factuur\n" +
            "Leverancier: Coolblue B.V.\n" +
            "Bankrekening: NL50INGB0001234567\n" +
            "BIC: INGBNL2A\n" +
            "Klant naam: Pino Bluebird\n" +
            "Adres: Sessamestreet 32\n" +
            "Datum: 19-04-2014\n" +
            "Referentie: SDMPP373MPP15\n" +
            "Totaal: 593,36\n";

        // Result text: structured key:value that the Phase-1 value-driven extraction reads
        String resultText =
            "Leverancier naam: Coolblue B.V.\n" +
            "Klant naam: Pino Bluebird\n" +
            "Factuuradres: Sessamestreet 32\n" +
            "Datum: 19-04-2014\n" +
            "IBAN: NL50INGB0001234567\n" +
            "BIC: INGBNL2A\n" +
            "Referentie: SDMPP373MPP15\n" +
            "Totaal: 593,36\n";

        Map<String, Object> result = writer.deduceExpected(List.of(sourceText), resultText);

        // ── Assert no PII reached the HTTP layer ─────────────────────────────
        verify(postRequestedFor(urlEqualTo("/v1/messages"))
            .withRequestBody(notMatching(".*Coolblue.*")));
        verify(postRequestedFor(urlEqualTo("/v1/messages"))
            .withRequestBody(notMatching(".*Pino Bluebird.*")));
        verify(postRequestedFor(urlEqualTo("/v1/messages"))
            .withRequestBody(notMatching(".*Sessamestreet.*")));
        verify(postRequestedFor(urlEqualTo("/v1/messages"))
            .withRequestBody(notMatching(".*INGBNL2A.*")));
        verify(postRequestedFor(urlEqualTo("/v1/messages"))
            .withRequestBody(notMatching(".*SDMPP373MPP15.*")));
        verify(postRequestedFor(urlEqualTo("/v1/messages"))
            .withRequestBody(notMatching(".*NL50INGB.*")));

        // ── The returned map has the REAL values (tokens reversed) ────────────
        assertThat(result).isNotEmpty();
        // "leverancier" → NAME_2 (token assignment order: Sessamestreet=NAME_1, Coolblue=NAME_2)
        //   → reversed to "Coolblue B.V." (the second-longest known value)
        assertThat(result).containsKey("leverancier");
        // IBAN_1 → original IBAN
        assertThat(result).containsKey("iban");
        String ibanVal = String.valueOf(result.get("iban"));
        assertThat(ibanVal).contains("NL50");
    }
}
