package io.docflow.core.gen.pkg;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PackageManifest(
    String name,
    String version,
    String engineVersion,
    String minEngineVersion,
    String publicKeyBase64,
    String signatureBase64,
    List<ExampleSummary> examples
) {
    public record ExampleSummary(String name, boolean passed) {}
}
