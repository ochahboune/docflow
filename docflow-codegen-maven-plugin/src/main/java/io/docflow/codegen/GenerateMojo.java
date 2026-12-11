package io.docflow.codegen;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Generates the target DTO record for a docflow mapping module.
 *
 * <p>Binds to {@code generate-sources}. Reads the module's {@code template.docx}
 * for the {@code {{tags}}}, the aligned {@code B_exemple.docx} for sample
 * values + labels, and {@code module.properties} for role overrides. Writes
 * the record to {@code target/generated-sources/docflow/&lt;package&gt;/&lt;Class&gt;.java}
 * and adds that folder to the project's compile source roots.</p>
 */
@Mojo(name = "generate", defaultPhase = LifecyclePhase.GENERATE_SOURCES, threadSafe = true)
public class GenerateMojo extends AbstractMojo {

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    /** docx template with the {{tag}} placeholders. */
    @Parameter(required = true)
    private String template;

    /** docx example filled with the production values that match the template tags. */
    @Parameter(required = true)
    private String example;

    /** Optional role/default overrides (one {@code tag=role[,arg]} per line). */
    @Parameter(defaultValue = "${project.basedir}/src/main/resources/module.properties")
    private String moduleProperties;

    /** Where to write the generated .java. */
    @Parameter(defaultValue = "${project.build.directory}/generated-sources/docflow")
    private String outputDirectory;

    /** Target package, e.g. {@code io.docflow.mapping.cra}. */
    @Parameter(required = true)
    private String packageName;

    /** Target class name, e.g. {@code CraFactureTarget}. */
    @Parameter(required = true)
    private String className;

    @Override
    public void execute() throws MojoExecutionException {
        Path tpl = Path.of(template);
        Path ex  = Path.of(example);
        Path overridesPath = Path.of(moduleProperties);
        if (!Files.exists(tpl)) throw new MojoExecutionException("template not found: " + tpl);
        if (!Files.exists(ex))  throw new MojoExecutionException("example not found: " + ex);

        List<PlaceholderScan.Scanned> scanned;
        try {
            scanned = PlaceholderScan.scan(tpl, ex);
        } catch (Exception e) {
            throw new MojoExecutionException("placeholder scan failed", e);
        }
        getLog().info("docflow-codegen: " + scanned.size()
            + " unique tag(s) in " + tpl.getFileName());

        Properties overrides = new Properties();
        if (Files.exists(overridesPath)) {
            try (var r = Files.newBufferedReader(overridesPath)) { overrides.load(r); }
            catch (IOException e) { throw new MojoExecutionException("reading " + overridesPath, e); }
        }

        List<Inference.Field> fields = new ArrayList<>();
        for (PlaceholderScan.Scanned s : scanned) {
            Inference.Field f = Inference.infer(s.tag(), s.sampleValue(), s.label(), overrides);
            getLog().info(String.format(
                "  %-22s label=%-24s B-value=%-28s → %s  role=%s  fmt=%s",
                s.tag(),
                "\"" + ellipsis(f.label(), 22) + "\"",
                "\"" + ellipsis(s.sampleValue(), 26) + "\"",
                f.javaType(), f.role(), f.format()));
            fields.add(f);
        }

        Path pkgDir = Path.of(outputDirectory).resolve(packageName.replace('.', '/'));
        try { Files.createDirectories(pkgDir); }
        catch (IOException e) { throw new MojoExecutionException("mkdir " + pkgDir, e); }
        Path outFile = pkgDir.resolve(className + ".java");
        String src = RecordWriter.render(packageName, className, fields);
        try { Files.writeString(outFile, src); }
        catch (IOException e) { throw new MojoExecutionException("writing " + outFile, e); }

        getLog().info("docflow-codegen: wrote " + outFile);
        project.addCompileSourceRoot(outputDirectory);
    }

    private static String ellipsis(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max - 1) + "…";
    }
}
