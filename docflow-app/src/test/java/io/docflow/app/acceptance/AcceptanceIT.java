package io.docflow.app.acceptance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import io.docflow.app.legacy.ai.ClaudeMappingWriter;
import io.docflow.app.storage.entity.ExampleEntity;
import io.docflow.app.storage.repository.ExampleRepository;
import io.docflow.app.storage.repository.MappingRepository;
import io.docflow.core.legacy.ai.MappingWriter;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * One-journey acceptance test encoding every browser check done to date.
 *
 * Run with: cd docflow-app && mvn -q verify -Pacceptance
 *
 * Expected initial failures: A, C, D, E (known bugs before fixes).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@WithMockUser
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Import(AcceptanceIT.WireMockMappingWriterConfig.class)
class AcceptanceIT {

    // ── WireMock lifecycle ────────────────────────────────────────────────────

    static WireMockServer wireMock;

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(18450);
        wireMock.start();
    }

    @AfterAll
    static void stopWireMock() {
        wireMock.stop();
    }

    @TestConfiguration
    static class WireMockMappingWriterConfig {
        @Bean
        @Primary
        MappingWriter mappingWriter() {
            return new ClaudeMappingWriter("test-key", "claude-haiku-4-5-20251001", null,
                "http://localhost:18450");
        }
    }

    // ── Journey state ─────────────────────────────────────────────────────────

    static Long projectId;
    static Long transformationId;
    static Long manualMappingId;

    // ── Injected beans ────────────────────────────────────────────────────────

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired MappingRepository mappingRepository;
    @Autowired ExampleRepository exampleRepository;

    // ── Fixture constants ─────────────────────────────────────────────────────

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
        "Printen? Niet nodig.\n" +
        "Alles voor een glimlach.";

    static final String ATTENDU_CSV =
        "leverancier,factuurnummer,date_facture,iban,montant_ht,tva,montant_ttc\n" +
        "Coolblue B.V.,993548900,19 april 2014,NL50INGB0683251309,593.36,124.61,717.97";

    // Known-good 2-field mapping YAML (leverancier + factuurnummer)
    static final String MANUAL_MAPPING_YAML =
        "fields:\n" +
        "  - name: leverancier\n" +
        "    anchor: 'FACTUUR\\.'\n" +
        "    position: SAME_LINE\n" +
        "    valueType: string\n" +
        "    required: false\n" +
        "  - name: factuurnummer\n" +
        "    anchor: actuurnummer\n" +
        "    position: SAME_LINE\n" +
        "    valuePattern: '(\\d+)'\n" +
        "    valueType: string\n" +
        "    required: true\n";

    // deduceExpected stub: returns real values so they reach the generate prompt unchanged
    static final String DEDUCE_INNER =
        "{\"leverancier\":\"Coolblue B.V.\",\"factuurnummer\":\"993548900\"}";

    // generate stub: minimal valid 2-field mapping
    static final String GENERATE_INNER =
        "{\"supplierId\":\"COOL001\",\"issuerName\":\"TEXT_1\",\"fields\":[" +
        "{\"name\":\"leverancier\",\"anchor\":\"FACTUUR\",\"position\":\"SAME_LINE\"," +
        "\"valuePattern\":null,\"valueType\":\"string\",\"required\":false}," +
        "{\"name\":\"factuurnummer\",\"anchor\":\"actuurnummer\",\"position\":\"SAME_LINE\"," +
        "\"valuePattern\":\"(\\\\d+)\",\"valueType\":\"string\",\"required\":true}" +
        "]}";

    // ── WireMock response builder ──────────────────────────────────────────────

    private static String claudeResponse(String innerJson) {
        try {
            String escaped = new ObjectMapper().writeValueAsString(innerJson);
            return "{\"id\":\"msg_x\",\"type\":\"message\",\"role\":\"assistant\"," +
                   "\"content\":[{\"type\":\"text\",\"text\":" + escaped + "}]," +
                   "\"model\":\"claude-haiku-4-5-20251001\",\"stop_reason\":\"end_turn\"," +
                   "\"stop_sequence\":null,\"usage\":{\"input_tokens\":200,\"output_tokens\":50}}";
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // ── 0: Setup project + transformation ─────────────────────────────────────

    @Test
    @Order(1)
    void setup() throws Exception {
        MvcResult rp = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"AcceptanceProject\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated()).andReturn();
        projectId = id(rp);

        MvcResult rt = mockMvc.perform(post("/api/v1/projects/{id}/transformations", projectId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"CoolblueInvoice\"}"))
            .andExpect(status().isCreated()).andReturn();
        transformationId = id(rt);
    }

    // ── A: generate-mapping-from-docs must not send raw PII to Claude ─────────
    //
    // Bug: anonymiseExpected() does a direct tokenMap lookup for the full value
    // "Coolblue B.V.". That key doesn't exist (only "Coolblue" and "B.V." do,
    // as separate tokens). So "Coolblue B.V." passes through unchanged into the
    // generate prompt — a PII leak.
    //
    // EXPECTED INITIAL STATE: FAILS

    @Test
    @Order(2)
    void a_generate_from_docs_sends_no_pii() throws Exception {
        wireMock.resetAll();
        wireMock.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/messages"))
            .inScenario("gen").whenScenarioStateIs("Started")
            .willReturn(WireMock.aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(claudeResponse(DEDUCE_INNER)))
            .willSetStateTo("step_generate"));
        wireMock.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/messages"))
            .inScenario("gen").whenScenarioStateIs("step_generate")
            .willReturn(WireMock.aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(claudeResponse(GENERATE_INNER))));

        mockMvc.perform(post("/api/v1/transformations/{id}/examples", transformationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sourceTexts", List.of(COOLBLUE_TEXT),
                    "resultText", ATTENDU_CSV,
                    "sourceFileNames", List.of("coolblue1.pdf"),
                    "resultFileName", "coolblue1_attendu.csv"
                ))))
            .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/transformations/{id}/generate-mapping-from-docs",
                transformationId))
            .andExpect(status().is2xxSuccessful());

        List<ServeEvent> events = wireMock.getAllServeEvents();
        assertThat(events)
            .as("Expected at least 2 calls to Claude (deduceExpected + generate)")
            .hasSizeGreaterThanOrEqualTo(2);

        for (ServeEvent event : events) {
            String body = event.getRequest().getBodyAsString();
            assertThat(body)
                .as("A: Claude request body must not contain 'Coolblue B.V.' " +
                    "(PII leak via anonymiseExpected bug)")
                .doesNotContain("Coolblue B.V.");     // FAILS: leaked via anonymiseExpected
            assertThat(body)
                .as("A: IBAN must not appear in any Claude request")
                .doesNotContain("NL50INGB0683251309");
            assertThat(body)
                .as("A: Person name must not appear in any Claude request")
                .doesNotContain("Pino Bluebird");
        }
    }

    // ── B: deduceExpected resolves "TEXT_1 TEXT_2" → "Coolblue B.V." ─────────
    //
    // Fixed in commit 748654f. Must stay green.
    //
    // EXPECTED INITIAL STATE: PASSES

    @Test
    @Order(3)
    void b_deduce_expected_resolves_multiword_tokens() throws Exception {
        wireMock.resetAll();
        // "leverancier" is in DICT → kept. "Coolblue" → TEXT_1, "B.V." → TEXT_2.
        String src = "Leverancier: Coolblue B.V.\nTotaal: 593,36";
        String res = "leverancier,totaal\nCoolblue B.V.,593.36";

        wireMock.stubFor(WireMock.post(WireMock.urlEqualTo("/v1/messages"))
            .willReturn(WireMock.aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(claudeResponse("{\"leverancier\":\"TEXT_1 TEXT_2\"}"))));

        ClaudeMappingWriter writer = new ClaudeMappingWriter(
            "test-key", "claude-haiku-4-5-20251001", null, "http://localhost:18450");
        Map<String, Object> result = writer.deduceExpected(List.of(src), res);

        assertThat(result)
            .as("B: 'TEXT_1 TEXT_2' must be resolved to the original multi-word value 'Coolblue B.V.'")
            .containsEntry("leverancier", "Coolblue B.V.");
    }

    // ── C + D: validated mapping transitions to NEEDS_UPDATE after rescore ─────
    //
    // Setup (Order 4): create + validate a mapping against coolblue1 expected values.
    //
    // C (Order 5): add a conflicting example; rescore response must include the
    //   VALIDATED mapping (currently skipped with `if (VALIDATED) continue`).
    //
    // D (Order 6): after rescore the mapping state must be NEEDS_UPDATE.
    //
    // EXPECTED INITIAL STATE: Order 4 passes; C and D fail

    @Test
    @Order(4)
    void setup_manual_mapping_and_validate() throws Exception {
        MvcResult mc = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", transformationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("definition", MANUAL_MAPPING_YAML))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.state").value("DRAFT"))
            .andReturn();
        manualMappingId = id(mc);

        // Attach expected JSON to the first example so rescore can compare
        List<ExampleEntity> examples = exampleRepository.findByTransformationId(transformationId);
        assertThat(examples).as("Should have 1 example from Section A").isNotEmpty();
        ExampleEntity first = examples.get(0);
        first.setExpectedJson("{\"leverancier\":\"Coolblue B.V.\",\"factuurnummer\":\"993548900\"}");
        exampleRepository.save(first);

        // Rescore: leverancier + factuurnummer must both pass
        mockMvc.perform(post("/api/v1/transformations/{id}/rescore-mappings", transformationId))
            .andExpect(status().isOk());

        MvcResult get = mockMvc.perform(get("/api/v1/mappings/{id}", manualMappingId))
            .andExpect(status().isOk()).andReturn();
        List<?> ff = (List<?>) objectMapper.readValue(
            get.getResponse().getContentAsString(), Map.class).get("failingFields");
        assertThat(ff).as("Mapping must pass against coolblue1 expected values").isEmpty();

        // Submit → READY_FOR_VALIDATION → VALIDATED
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", manualMappingId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("READY_FOR_VALIDATION"));
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", manualMappingId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("VALIDATED"));
    }

    @Test
    @Order(5)
    void c_rescore_response_includes_validated_mapping() throws Exception {
        // Add a conflicting example: source has no "FACTUUR." → leverancier extraction fails
        mockMvc.perform(post("/api/v1/transformations/{id}/examples", transformationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "sourceTexts", List.of("Fournisseur: ACME Corp\nNumero: 12345"),
                    "resultText", "leverancier,factuurnummer\nACME Corp,12345",
                    "expectedJson", "{\"leverancier\":\"ACME Corp\",\"factuurnummer\":\"12345\"}",
                    "sourceFileNames", List.of("other.pdf"),
                    "resultFileName", "other_attendu.csv"
                ))))
            .andExpect(status().isCreated());

        MvcResult rescore = mockMvc.perform(
                post("/api/v1/transformations/{id}/rescore-mappings", transformationId))
            .andExpect(status().isOk()).andReturn();

        List<?> rescored = objectMapper.readValue(
            rescore.getResponse().getContentAsString(), List.class);

        boolean validatedMappingInResponse = rescored.stream()
            .anyMatch(item -> manualMappingId.equals(
                ((Number) ((Map<?, ?>) item).get("id")).longValue()));

        assertThat(validatedMappingInResponse)
            .as("C: rescore response must include the VALIDATED mapping " +
                "(currently skipped — `if (VALIDATED) continue` in rescoreMappings)")
            .isTrue(); // FAILS: mapping is skipped, not in response
    }

    @Test
    @Order(6)
    void d_validated_mapping_becomes_needs_update_after_conflicting_rescore() throws Exception {
        MvcResult get = mockMvc.perform(get("/api/v1/mappings/{id}", manualMappingId))
            .andExpect(status().isOk()).andReturn();
        Map<?, ?> m = objectMapper.readValue(get.getResponse().getContentAsString(), Map.class);

        assertThat(m.get("state"))
            .as("D: VALIDATED mapping must transition to NEEDS_UPDATE when conflicting " +
                "examples are present (NEEDS_UPDATE state does not exist yet)")
            .isEqualTo("NEEDS_UPDATE"); // FAILS: state stays VALIDATED
    }

    // ── E: NEEDS_UPDATE mapping can be re-submitted ───────────────────────────
    //
    // After fixing D, submitMapping must accept NEEDS_UPDATE → READY_FOR_VALIDATION.
    // Currently submitMapping only allows DRAFT.
    //
    // EXPECTED INITIAL STATE: FAILS (409 Conflict)

    @Test
    @Order(7)
    void e_needs_update_allows_submit() throws Exception {
        // Force NEEDS_UPDATE + clear failingFields (simulates: user fixed the mapping + rescored)
        mappingRepository.findById(manualMappingId).ifPresent(m -> {
            m.setState("NEEDS_UPDATE");
            m.setFailingFields(null);
            mappingRepository.save(m);
        });

        mockMvc.perform(post("/api/v1/mappings/{id}/submit", manualMappingId))
            .andExpect(status().isOk()) // FAILS: 409 Conflict (only DRAFT allowed)
            .andExpect(jsonPath("$.state").value("READY_FOR_VALIDATION"));
    }

    // ── F: error messages are in French ──────────────────────────────────────
    //
    // Fixed in commit 748654f. Must stay green.
    //
    // EXPECTED INITIAL STATE: PASSES

    @Test
    @Order(8)
    void f_error_messages_are_in_french() throws Exception {
        // F.1 — empty definition → 422 with French text
        MvcResult mc1 = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", transformationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"definition\":\"{}\"}"))
            .andExpect(status().isCreated()).andReturn();
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", id(mc1)))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.error", containsString("vide")));

        // F.2 — zero fields → 422 "aucun champ"
        MvcResult mc2 = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", transformationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("definition", "fields: []"))))
            .andExpect(status().isCreated()).andReturn();
        mockMvc.perform(post("/api/v1/mappings/{id}/submit", id(mc2)))
            .andExpect(status().isUnprocessableEntity())
            .andExpect(jsonPath("$.error", containsString("aucun champ")));

        // F.3 — validate without submit → 409 with "état" in French message
        MvcResult mc3 = mockMvc.perform(post("/api/v1/transformations/{id}/mappings", transformationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("definition",
                    "fields:\n  - name: f1\n    anchor: test\n    position: SAME_LINE\n" +
                    "    valueType: string\n    required: false\n"))))
            .andExpect(status().isCreated()).andReturn();
        mockMvc.perform(post("/api/v1/mappings/{id}/validate", id(mc3)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error", containsString("état")));
    }

    // ── G: export endpoint is accessible ─────────────────────────────────────
    //
    // EXPECTED INITIAL STATE: PASSES

    @Test
    @Order(9)
    void g_export_returns_200() throws Exception {
        mockMvc.perform(get("/api/v1/projects/{id}/export", projectId)
                .param("format", "json"))
            .andExpect(status().isOk());
    }

    // ── Helper ────────────────────────────────────────────────────────────────

    private Long id(MvcResult r) throws Exception {
        return ((Number) objectMapper.readValue(
            r.getResponse().getContentAsString(), Map.class).get("id")).longValue();
    }
}
