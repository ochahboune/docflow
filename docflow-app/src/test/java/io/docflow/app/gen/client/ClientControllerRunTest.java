package io.docflow.app.gen.client;

import io.docflow.app.gen.pkg.PackageStore;
import io.docflow.app.gen.signing.SigningService;
import io.docflow.core.gen.pkg.*;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class ClientControllerRunTest {

    @Autowired MockMvc mvc;
    @Autowired PackageStore packageStore;
    @Autowired SigningService signingService;

    String packageId;

    private static final String LOGIC_YAML = """
        version: "1"
        name: "CRA → Facture"
        fields:
          - name: jours
            type: number
            source: from_a
          - name: taux
            type: amount
            source: from_a
          - name: montant_ht
            type: amount
            source: formula
            formula: "jours * taux"
        checks: []
        """;

    private static final String CUSTOMER_YAML = """
        version: "1"
        readers:
          - field: jours
            label: "Nombre de jours"
            where: same_line
            type: number
          - field: taux
            label: "Taux journalier"
            where: same_line
            type: amount
        collection_readers: []
        """;

    @BeforeEach
    void importPackage() throws Exception {
        byte[] docA = buildDocx("Nombre de jours : 19", "Taux journalier : 3000");
        Map<String, Object> expected = Map.of("montant_ht", "57000.00");
        DfpkgContents contents = new DfpkgContents(LOGIC_YAML, CUSTOMER_YAML, null,
            List.of(new ExamplePair("ex-01", docA, "docx", expected)));
        byte[] pkg = DfpkgWriter.write(contents, "CRA → Facture", "1.0.0",
            signingService.privateKey(), signingService.publicKeyBase64());
        packageId = packageStore.importPackage(pkg);
    }

    // ---- 1. run screen loads ------------------------------------------------

    @Test
    @WithMockUser
    void runScreen_forImportedPackage_loads() throws Exception {
        mvc.perform(get("/client/run/" + packageId))
           .andExpect(status().isOk())
           .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML));
    }

    // ---- 2. generate returns JSON result ------------------------------------

    @Test
    @WithMockUser
    void generate_withManualInputs_returnsJsonResult() throws Exception {
        String body = """
            {"jours":"19","taux":"3000.00"}
            """;
        mvc.perform(post("/client/run/" + packageId + "/generate").with(csrf())
            .contentType(MediaType.APPLICATION_JSON).content(body))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.allPassed").value(true))
           .andExpect(jsonPath("$.computedValues.montant_ht").value("57 000,00"));
    }

    // ---- helpers ------------------------------------------------------------

    private byte[] buildDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
