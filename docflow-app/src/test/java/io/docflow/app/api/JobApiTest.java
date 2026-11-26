package io.docflow.app.api;

import io.docflow.app.storage.entity.JobEntity;
import io.docflow.app.storage.repository.JobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class JobApiTest {

    @Autowired MockMvc mockMvc;
    @Autowired JobRepository jobRepository;

    @Test
    void list_jobs_returns_array() throws Exception {
        mockMvc.perform(get("/api/v1/jobs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isArray());
    }

    @Test
    void get_job_by_id() throws Exception {
        JobEntity job = new JobEntity();
        job.setType("extraction");
        job.setState("PENDING");
        job.setCreatedAt(LocalDateTime.now());
        job = jobRepository.save(job);

        mockMvc.perform(get("/api/v1/jobs/{id}", job.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.type").value("extraction"))
            .andExpect(jsonPath("$.state").value("PENDING"));
    }

    @Test
    void get_nonexistent_job_returns_404() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/99999"))
            .andExpect(status().isNotFound());
    }
}
