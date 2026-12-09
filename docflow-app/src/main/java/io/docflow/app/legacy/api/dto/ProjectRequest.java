package io.docflow.app.legacy.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class ProjectRequest {

    @NotBlank
    @Size(max = 255)
    private String name;

    @Size(max = 20)
    private String cloudPolicy = "local";

    public ProjectRequest() {}

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getCloudPolicy() { return cloudPolicy; }
    public void setCloudPolicy(String cloudPolicy) { this.cloudPolicy = cloudPolicy; }
}
