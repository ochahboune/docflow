package io.docflow.app.ui;

import io.docflow.app.storage.repository.ProjectRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@RequestMapping("/ui")
public class UiController {

    private final ProjectRepository projectRepository;

    public UiController(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    @GetMapping("/login")
    public String login(@RequestParam(value = "error", required = false) String error,
                        @RequestParam(value = "logout", required = false) String logout,
                        Model model) {
        if (error != null) {
            model.addAttribute("loginError", true);
        }
        if (logout != null) {
            model.addAttribute("loggedOut", true);
        }
        return "login";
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
}
