package io.docflow.app.legacy.ui;

import io.docflow.app.storage.repository.ProjectRepository;
import io.docflow.app.storage.repository.TransformationRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

@Controller
@RequestMapping("/ui")
@ConditionalOnProperty(name = "docflow.legacy.enabled", havingValue = "true")
public class LegacyUiController {

    private final ProjectRepository projectRepository;
    private final TransformationRepository transformationRepository;

    public LegacyUiController(ProjectRepository projectRepository,
                               TransformationRepository transformationRepository) {
        this.projectRepository = projectRepository;
        this.transformationRepository = transformationRepository;
    }

    @GetMapping({"", "/"})
    public String uiRoot() {
        return "redirect:/ui/projects";
    }

    @GetMapping("/projects")
    @PreAuthorize("isAuthenticated()")
    public String projects(Model model) {
        model.addAttribute("projects", projectRepository.findAll());
        return "projects";
    }

    @GetMapping("/projects/{id}")
    @PreAuthorize("isAuthenticated()")
    public String project(@PathVariable Long id, Model model) {
        projectRepository.findById(id).ifPresent(p -> model.addAttribute("project", p));
        return "project";
    }

    @GetMapping("/inbox")
    @PreAuthorize("isAuthenticated()")
    public String inbox(Model model) {
        return "inbox";
    }

    @GetMapping("/transformations/{id}")
    @PreAuthorize("isAuthenticated()")
    public String transformation(@PathVariable Long id, Model model) {
        transformationRepository.findById(id).ifPresent(t -> {
            model.addAttribute("transformation", t);
            model.addAttribute("project", t.getProject());
        });
        return "transformation";
    }
}
