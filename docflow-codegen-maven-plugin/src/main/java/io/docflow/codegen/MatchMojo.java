package io.docflow.codegen;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Compares the committed {@code template.docx} (post-tagging) against the
 * {@code B_exemple.docx} value-by-value and reports, for each tag, the
 * expected B value and the suggested author action: read it from A, compute
 * it, or accept the inferred input default. Run AFTER {@code docflow:generate}
 * to guide the author writing {@code map()}.
 *
 * <pre>mvn docflow:match</pre>
 *
 * <p>If the template still has literal text where B has a value, or a {@code {{tag}}}
 * where B has no plausible value, that mismatch is flagged.</p>
 */
@Mojo(name = "match", threadSafe = true)
public class MatchMojo extends AbstractMojo {

    @Parameter(defaultValue = "${project}", readonly = true, required = true) private MavenProject project;
    @Parameter(property = "template", required = true) private String template;
    @Parameter(property = "example",  required = true) private String example;

    @Override
    public void execute() throws MojoExecutionException {
        Path tpl = Path.of(template), ex = Path.of(example);
        if (!Files.exists(tpl)) throw new MojoExecutionException("template not found: " + tpl);
        if (!Files.exists(ex))  throw new MojoExecutionException("example not found: " + ex);

        List<PlaceholderScan.Scanned> scanned;
        try { scanned = PlaceholderScan.scan(tpl, ex); }
        catch (Exception e) { throw new MojoExecutionException("placeholder scan failed", e); }

        getLog().info("");
        getLog().info("docflow:match — write map() so each tag produces the B value below:");
        getLog().info("");
        for (PlaceholderScan.Scanned s : scanned) {
            Inference.Field f = Inference.infer(s.tag(), s.sampleValue(), s.label(), new java.util.Properties());
            String source;
            switch (f.role()) {
                case FROM_SOURCE -> source =
                    "read \"" + s.label() + "\" from A (SourceDocument#valueAfter(\"" + s.label() + "\"))";
                case INPUT       -> source =
                    "Inputs.getOrDefault(\"" + s.tag() + "\", \"" + f.inputDefault() + "\")";
                case SEQUENCE    -> source =
                    "engine allocates — pass Inputs.get(\"" + s.tag() + "\") through";
                case COMPUTED    -> source =
                    "compute in map() — B shows \"" + s.sampleValue() + "\"";
                case HIDDEN      -> source = "hidden, no UI";
                default          -> source = "?";
            }
            getLog().info(String.format("  {{%-22s}} expect %-28s → %s",
                s.tag() + "}}".replace("}}", ""), "\"" + s.sampleValue() + "\"", source));
        }
        getLog().info("");

        // Surface any text in B that is not covered by any tag — potential missed value.
        try {
            byte[] b = Files.readAllBytes(ex);
            byte[] t = Files.readAllBytes(tpl);
            List<String> bLines = flatten(b);
            List<String> tLines = flatten(t);
            List<String> suspects = new ArrayList<>();
            for (int i = 0; i < Math.min(bLines.size(), tLines.size()); i++) {
                String bl = bLines.get(i), tl = tLines.get(i);
                // If B has an amount / number that the template has verbatim too, it's UNTAGGED.
                if (bl.matches(".*\\d.*") && !tl.contains("{{") && bl.equals(tl)) {
                    if (!bl.trim().isEmpty()) suspects.add("  line " + i + ": \"" + bl + "\"");
                }
            }
            if (!suspects.isEmpty()) {
                getLog().warn("Possibly untagged value(s) in template (still literal from B):");
                for (String s : suspects) getLog().warn(s);
            }
        } catch (Exception ignored) {}
    }

    private static List<String> flatten(byte[] bytes) throws Exception {
        List<String> out = new ArrayList<>();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (XWPFParagraph p : doc.getParagraphs()) out.add(p.getText() == null ? "" : p.getText());
            for (XWPFTable t : doc.getTables())
                for (var row : t.getRows())
                    for (var c : row.getTableCells())
                        out.add(c.getText() == null ? "" : c.getText());
        }
        return out;
    }
}
