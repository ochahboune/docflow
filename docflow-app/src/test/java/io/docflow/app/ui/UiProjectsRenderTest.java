package io.docflow.app.ui;

import io.docflow.app.storage.entity.ProjectEntity;
import io.docflow.app.storage.entity.WorkspaceEntity;
import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.WorkspaceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Verifies that the Thymeleaf projects template actually renders persisted project data.
 * WEAK 4.3: rendered content (project names) must appear in the HTML output.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@WithMockUser
class UiProjectsRenderTest {

    @Autowired MockMvc mockMvc;
    @Autowired ProjectRepository projectRepository;
    @Autowired WorkspaceRepository workspaceRepository;

    @Test
    void projects_page_renders_project_name_in_html() throws Exception {
        WorkspaceEntity ws = workspaceRepository.findAll().get(0);
        ProjectEntity project = new ProjectEntity();
        project.setWorkspace(ws);
        project.setName("Acme Invoice Verification");
        project.setCloudPolicy("local");
        project.setCreatedAt(LocalDateTime.now());
        project.setUpdatedAt(LocalDateTime.now());
        projectRepository.save(project);

        mockMvc.perform(get("/ui/projects"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andExpect(content().string(containsString("Acme Invoice Verification")));
    }

    @Test
    void projects_page_shows_table_header_regardless_of_data() throws Exception {
        mockMvc.perform(get("/ui/projects"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andExpect(content().string(containsString("Projets")));
    }
}
