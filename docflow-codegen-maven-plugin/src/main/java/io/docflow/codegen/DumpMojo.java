package io.docflow.codegen;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/**
 * Prints every {{tag}} in the template, its label, inferred type, format, role
 * and the matching sample value in B. No files written, no code generated —
 * a human-readable snapshot for the author.
 *
 * <pre>mvn docflow:dump</pre>
 */
@Mojo(name = "dump", threadSafe = true, requiresProject = true)
public class DumpMojo extends AbstractMojo {

    @Parameter(property = "template", required = true)
    private String template;

    @Parameter(property = "example", required = true)
    private String example;

    @Parameter(property = "moduleProperties",
               defaultValue = "${project.basedir}/src/main/resources/module.properties")
    private String moduleProperties;

    @Override
    public void execute() throws MojoExecutionException {
        Path tpl = Path.of(template);
        Path ex  = Path.of(example);
        if (!Files.exists(tpl)) throw new MojoExecutionException("template not found: " + tpl);
        if (!Files.exists(ex))  throw new MojoExecutionException("example not found: " + ex);

        List<PlaceholderScan.Scanned> scanned;
        try { scanned = PlaceholderScan.scan(tpl, ex); }
        catch (Exception e) { throw new MojoExecutionException("placeholder scan failed", e); }

        Properties overrides = new Properties();
        try {
            if (Files.exists(Path.of(moduleProperties)))
                try (var r = Files.newBufferedReader(Path.of(moduleProperties))) { overrides.load(r); }
        } catch (Exception e) { throw new MojoExecutionException("reading " + moduleProperties, e); }

        getLog().info("");
        getLog().info("docflow:dump — " + scanned.size() + " tag(s) in " + tpl.getFileName());
        getLog().info(String.format("%-24s %-28s %-30s %-12s %-14s %s",
            "TAG", "LABEL", "B SAMPLE", "TYPE", "ROLE", "FORMAT"));
        getLog().info("—".repeat(130));
        for (PlaceholderScan.Scanned s : scanned) {
            Inference.Field f = Inference.infer(s.tag(), s.sampleValue(), s.label(), overrides);
            getLog().info(String.format("%-24s %-28s %-30s %-12s %-14s %s",
                f.tag(),
                ellipsis(f.label(), 28),
                ellipsis(s.sampleValue(), 30),
                f.javaType(),
                roleShort(f.role(), f),
                f.format() == null ? "" : f.format()));
        }
        getLog().info("");
    }

    private static String roleShort(Inference.Role r, Inference.Field f) {
        return switch (r) {
            case FROM_SOURCE -> "from_source";
            case INPUT       -> "input=" + (f.inputDefault() == null ? "" : f.inputDefault());
            case COMPUTED    -> "computed";
            case HIDDEN      -> "hidden";
            case SEQUENCE    -> "sequence:" + f.sequenceFormat();
        };
    }

    private static String ellipsis(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
