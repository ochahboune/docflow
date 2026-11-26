package io.docflow.app.ui;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.containsString;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UiLocaleTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void login_page_defaults_to_french() throws Exception {
        mockMvc.perform(get("/ui/login"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("Connexion")));
    }

    @Test
    void login_page_switches_to_english_with_lang_param() throws Exception {
        mockMvc.perform(get("/ui/login").param("lang", "en"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("Sign in")));
    }
}
