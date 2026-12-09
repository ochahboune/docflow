package io.docflow.app.ai;

import io.docflow.app.legacy.ai.ClaudeMappingWriter;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 1: Whitelist anonymisation — no PII in any outbound Claude request.
 *
 * Uses WireMock to spy on the HTTP call made by deduceExpected.
 * Verifies:
 *   (a) no identifying value from the invoice appears in the request body
 *   (b) structural labels (actuurnummer:, Exclusief BTW, IBAN, 21%) are preserved
 */
@WireMockTest(httpPort = 18448)
class Coolblue1WhitelistTest {

    static final String COOLBLUE_TEXT =
        "FACTUUR. Coolblue B.V.\n" +
        "Dat betaal ik zelf wel. Weena 664\n" +
        "3012 CN  Rotterdam\n" +
        "Nederland\n" +
        "Pino Bluebird www.tabletcenter.nl\n" +
        "Sessamestreet 32\n" +
        "1025 RX Amsterdam KvK Rotterdam 24330087\n" +
        "  BTW NL810433941B01\n" +
        "F  actuurnummer: 993548900 IBAN NL50INGB0683251309\n" +
        "K  lantnummer: 6669263 BIC INGBNL2A\n" +
        "F  actuurdatum: 19 april 2014\n" +
        "Ordernummer: 12572103\n" +
        "Orderdatum: 18 april 2014\n" +
        "\n" +
        "Artikel Aantal Prijs per stuk BTW Prijs incl. BTW\n" +
        "Apple iPad Air Wifi 16 GB Zilver 1 € 399,00 21% € 399,00\n" +
        "Incl. Thuiskopieheffing: Thuiskopie €3.50 1 21% € 4,24\n" +
        "Serienummer: SDMPP373MPP15\n" +
        "Decoded Leather Slim Cover Apple iPad Air 2 Zwart 1 € 69,99 21% € 69,99\n" +
        "Nintendo 3DS XL Wit + Blauw 1 € 189,00 21% € 189,00\n" +
        "Nintendo AC-adapter 1 € 14,99 21% € 14,99\n" +
        "Mario Kart 7 3DS 1 € 44,99 21% € 44,99\n" +
        "Exclusief BTW € 593,36 Subtotaal € 717,97\n" +
        "BTW 21% € 124,61\n" +
        "Totaal € 717,97\n" +
        "Totaal € 717,97 'iDEAL' op 21 april 2015 € 717,97\n" +
        "\n" +
        "Printen? Niet nodig. Je kunt je factuur altijd terugvinden in je mail of in je Mijn Coolblue-account.\n" +
        "Alles voor een glimlach.";

    static final String RESULT_TEXT =
        "factuurnummer: 993548900\n" +
        "factuurdatum: 19 april 2014\n" +
        "iban: NL50INGB0683251309\n" +
        "exclusief_btw: 593,36\n" +
        "btw_bedrag: 124,61\n" +
        "totaal: 717,97\n";

    private static final String STUB_RESPONSE = """
        {
          "id":"msg_wb","type":"message","role":"assistant",
          "content":[{"type":"text","text":"{\\"factuurnummer\\":\\"NUM_1\\",\\"iban\\":\\"IBAN_1\\"}"}],
          "model":"claude-haiku-4-5-20251001","stop_reason":"end_turn","stop_sequence":null,
          "usage":{"input_tokens":200,"output_tokens":50}
        }
        """;

    // CSV format result — values are comma-separated without spaces between cells;
    // the whitespace tokenizer would keep "Bluebird,993548900,DATE_1,..." verbatim.
    static final String CSV_RESULT =
        "leverancier,klant,factuurnummer,klantnummer,factuurdatum,iban,exclusief_btw,btw_bedrag,totaal\n" +
        "Coolblue B.V.,Pino Bluebird,993548900,6669263,2014-04-19,NL50INGB0683251309,593.36,124.61,717.97";

    @Test
    void deduceExpected_csv_result_no_pii() throws Exception {
        stubFor(post(urlEqualTo("/v1/messages")).willReturn(aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(STUB_RESPONSE)));

        ClaudeMappingWriter writer = new ClaudeMappingWriter(
            "test-key", "claude-haiku-4-5-20251001", null, "http://localhost:18448");
        writer.deduceExpected(List.of(COOLBLUE_TEXT), CSV_RESULT);

        List<ServeEvent> events = getAllServeEvents();
        assertThat(events).as("exactly 1 HTTP call").hasSize(1);

        String body = events.get(0).getRequest().getBodyAsString();

        for (String prohibited : List.of("Pino", "Bluebird", "993548900", "6669263")) {
            assertThat(body).as("body must not contain '%s'", prohibited)
                            .doesNotContain(prohibited);
        }
    }

    @Test
    void deduceExpected_no_pii_in_request_body() throws Exception {
        stubFor(post(urlEqualTo("/v1/messages")).willReturn(aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody(STUB_RESPONSE)));

        ClaudeMappingWriter writer = new ClaudeMappingWriter(
            "test-key", "claude-haiku-4-5-20251001", null, "http://localhost:18448");
        writer.deduceExpected(List.of(COOLBLUE_TEXT), RESULT_TEXT);

        List<ServeEvent> events = getAllServeEvents();
        assertThat(events).as("exactly 1 HTTP call").hasSize(1);

        String body = events.get(0).getRequest().getBodyAsString();

        // (a) no PII / identifying values
        for (String prohibited : List.of(
                "Coolblue", "Pino", "Bluebird", "Sessamestreet",
                "Weena", "Rotterdam", "Amsterdam",
                "tabletcenter", "INGBNL2A", "SDMPP373MPP15",
                "993548900", "24330087", "6669263", "12572103")) {
            assertThat(body).as("body must not contain '%s'", prohibited)
                            .doesNotContain(prohibited);
        }

        // (b) structural labels preserved
        for (String label : List.of("actuurnummer:", "Exclusief BTW", "IBAN", "21%")) {
            assertThat(body).as("body must contain '%s'", label)
                            .contains(label);
        }
    }
}
