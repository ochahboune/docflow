package io.docflow.app.gen.atelier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class AtelierControllerTest {

    @Autowired MockMvc mvc;

    @Test
    @WithMockUser
    void atelierPageLoads() throws Exception {
        mvc.perform(get("/atelier"))
           .andExpect(status().isOk())
           .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML));
    }

    @Test
    @WithMockUser
    void uploadDocumentA_accepted() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
            "file", "cra.docx",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            buildMinimalDocx()
        );
        mvc.perform(multipart("/atelier/upload-a").file(file).with(csrf()))
           .andExpect(status().isOk());
    }

    @Test
    @WithMockUser
    void updateLogicYaml_validYaml_accepted() throws Exception {
        String yaml = """
            version: "1"
            name: "t"
            fields:
              - name: jours
                type: number
                source: from_a
            checks: []
            """;
        mvc.perform(post("/atelier/logic-yaml").with(csrf())
            .contentType(MediaType.TEXT_PLAIN).content(yaml))
           .andExpect(status().isOk());
    }

    @Test
    @WithMockUser
    void updateLogicYaml_invalidYaml_returnsFrenchError() throws Exception {
        mvc.perform(post("/atelier/logic-yaml").with(csrf())
            .contentType(MediaType.TEXT_PLAIN).content("fields: [invalid"))
           .andExpect(status().isBadRequest())
           .andExpect(content().string(org.hamcrest.Matchers.containsString("ligne")));
    }

    private byte[] buildMinimalDocx() throws Exception {
        try (org.apache.poi.xwpf.usermodel.XWPFDocument doc =
                 new org.apache.poi.xwpf.usermodel.XWPFDocument()) {
            doc.createParagraph().createRun().setText("test");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
