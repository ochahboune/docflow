package io.docflow.core.gen.pkg;

import java.util.List;

public record DfpkgContents(
    String logicYaml,
    String customerYaml,
    byte[] templateDocx,
    List<ExamplePair> examples
) {}
