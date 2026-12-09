package io.docflow.app.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.app.storage.entity.LayoutEntity;
import io.docflow.app.storage.entity.MappingEntity;
import io.docflow.app.storage.entity.TransformationEntity;
import io.docflow.app.storage.repository.LayoutRepository;
import io.docflow.app.storage.repository.MappingRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * UI-4: project-list badge and transformation-page badge must show the same mappingState.
 * Guards against priority-inversion where a newer DRAFT masks an existing VALIDATED mapping.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@WithMockUser
class TransformationStatusConsistencyTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper mapper;
    @Autowired TransformationRepository transformationRepo;
    @Autowired LayoutRepository layoutRepo;
    @Autowired MappingRepository mappingRepo;

    @Test
    void validatedMappingState_appearsInBothProjectListAndTransformationDetail() throws Exception {
        Long projectId = createProject("Status Test Project");
        Long transformationId = createTransformation(projectId, "Status Transformation");

        TransformationEntity t = transformationRepo.findById(transformationId).orElseThrow();
        LayoutEntity layout = layoutRepo.save(layout(t));
        // VALIDATED mapping created first
        mappingRepo.save(mapping(layout, "VALIDATED", LocalDateTime.now().minusHours(2)));
        // DRAFT mapping created after — must NOT shadow VALIDATED
        mappingRepo.save(mapping(layout, "DRAFT", LocalDateTime.now()));

        // Check via project-list API (used by projects.html JS)
        String listJson = mockMvc.perform(get("/api/v1/projects/" + projectId + "/transformations")
                .accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> listResult = mapper.readValue(listJson,
            mapper.getTypeFactory().constructCollectionType(List.class, Map.class));
        String stateFromList = (String) listResult.get(0).get("mappingState");

        // Check via transformation-detail API (used by transformation.html)
        String detailJson = mockMvc.perform(get("/api/v1/transformations/" + transformationId)
                .accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        @SuppressWarnings("unchecked")
        String stateFromDetail = (String) mapper.readValue(detailJson, Map.class).get("mappingState");

        assertThat(stateFromList).isEqualTo(stateFromDetail);
        assertThat(stateFromList).isEqualTo("VALIDATED");
    }

    @Test
    void noMappings_returnNone() throws Exception {
        Long projectId = createProject("Empty Project");
        Long transformationId = createTransformation(projectId, "Empty Transformation");

        String detailJson = mockMvc.perform(get("/api/v1/transformations/" + transformationId)
                .accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        @SuppressWarnings("unchecked")
        String state = (String) mapper.readValue(detailJson, Map.class).get("mappingState");
        assertThat(state).isEqualTo("NONE");
    }

    @Test
    void priorityOrder_validatedBeforeNeedsAi() throws Exception {
        Long projectId = createProject("Priority Test Project");
        Long transformationId = createTransformation(projectId, "Priority Transformation");

        TransformationEntity t = transformationRepo.findById(transformationId).orElseThrow();
        LayoutEntity layout = layoutRepo.save(layout(t));
        mappingRepo.save(mapping(layout, "VALIDATED", LocalDateTime.now().minusDays(1)));
        mappingRepo.save(mapping(layout, "NEEDS_AI", LocalDateTime.now()));

        String json = mockMvc.perform(get("/api/v1/transformations/" + transformationId)
                .accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        @SuppressWarnings("unchecked")
        String state = (String) mapper.readValue(json, Map.class).get("mappingState");
        assertThat(state).isEqualTo("VALIDATED");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private Long createProject(String name) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + name + "\",\"cloudPolicy\":\"local\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        @SuppressWarnings("unchecked")
        Map<String, Object> body = mapper.readValue(r.getResponse().getContentAsString(), Map.class);
        return ((Number) body.get("id")).longValue();
    }

    private Long createTransformation(Long projectId, String name) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/projects/" + projectId + "/transformations")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + name + "\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        @SuppressWarnings("unchecked")
        Map<String, Object> body = mapper.readValue(r.getResponse().getContentAsString(), Map.class);
        return ((Number) body.get("id")).longValue();
    }

    private LayoutEntity layout(TransformationEntity t) {
        LayoutEntity l = new LayoutEntity();
        l.setTransformation(t);
        l.setIdentityKey("key-test");
        l.setState("DRAFT");
        l.setCreatedAt(LocalDateTime.now());
        l.setUpdatedAt(LocalDateTime.now());
        return l;
    }

    private MappingEntity mapping(LayoutEntity layout, String state, LocalDateTime createdAt) {
        MappingEntity m = new MappingEntity();
        m.setLayout(layout);
        m.setState(state);
        m.setDefinition("{}");
        m.setCreatedAt(createdAt);
        return m;
    }
}
