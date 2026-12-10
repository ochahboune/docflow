package io.docflow.engine.cli;

import io.docflow.api.CheckResult;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.read.DocxReader;
import io.docflow.api.read.PdfReader;
import io.docflow.api.render.PdfConverter;
import io.docflow.api.render.Renderer;
import io.docflow.engine.load.LoadedMapping;
import io.docflow.engine.load.MappingLoader;
import io.docflow.engine.seq.H2SequenceStore;
import io.docflow.engine.web.Generator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Docflow CLI — invoked when the first argument is {@code list} or {@code run}.
 * Bypasses Spring Boot; wires the same MappingLoader + H2SequenceStore directly.
 */
public final class Cli {

    private Cli() {}

    public static boolean isCliInvocation(String arg) {
        return "list".equals(arg) || "run".equals(arg) || "--help".equals(arg) || "-h".equals(arg);
    }

    public static int run(String[] args) throws Exception {
        if (args.length == 0 || "--help".equals(args[0]) || "-h".equals(args[0])) {
            printUsage();
            return 0;
        }
        return switch (args[0]) {
            case "list" -> list();
            case "run"  -> runCommand(Arrays.copyOfRange(args, 1, args.length));
            default     -> { printUsage(); yield 1; }
        };
    }

    private static int list() {
        MappingLoader loader = new MappingLoader(env("DOCFLOW_MAPPINGS_DIR", "./mappings"));
        loader.reload();
        if (loader.all().isEmpty()) {
            System.out.println("Aucune transformation chargée depuis ./mappings/");
            return 0;
        }
        for (LoadedMapping lm : loader.all()) {
            System.out.println(lm.id() + "  —  " + lm.mapping().name() + "  (" + lm.jarName() + ")");
        }
        return 0;
    }

    private static int runCommand(String[] args) throws Exception {
        Map<String, String> opts = parseOpts(args);
        String mappingId = opts.get("--mapping");
        String inPath    = opts.get("--in");
        String outDir    = opts.getOrDefault("--out", "./output");
        boolean dryRun   = opts.containsKey("--dry-run");

        if (mappingId == null || inPath == null) {
            System.err.println("Usage: docflow run --mapping <id> --in <path> [--set k=v]* [--out <dir>] [--dry-run]");
            return 1;
        }
        Map<String, String> inputs = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : opts.entrySet()) {
            if (e.getKey().startsWith("--set:")) inputs.put(e.getKey().substring("--set:".length()), e.getValue());
        }

        MappingLoader loader = new MappingLoader(env("DOCFLOW_MAPPINGS_DIR", "./mappings"));
        loader.reload();
        LoadedMapping lm = loader.byId(mappingId).orElse(null);
        if (lm == null) {
            System.err.println("Transformation inconnue : " + mappingId);
            return 1;
        }

        H2SequenceStore sequences = new H2SequenceStore(env("DOCFLOW_DATA_DIR", "./data"));
        PdfConverter    pdf       = new PdfConverter(env("DOCFLOW_LIBREOFFICE", null));
        Generator       gen       = new Generator(sequences, pdf);

        byte[] bytes = Files.readAllBytes(Path.of(inPath));
        String fn    = Path.of(inPath).getFileName().toString();
        SourceDocument sd = fn.toLowerCase().endsWith(".pdf")
            ? PdfReader.read(bytes, Locale.forLanguageTag("fr-MA"))
            : DocxReader.read(bytes, Locale.forLanguageTag("fr-MA"));

        try {
            Generator.Output out = gen.generate(lm, sd, inputs, dryRun);
            // Print every field
            for (var e : out.target().entrySet()) {
                System.out.println(e.getKey() + " = " + e.getValue());
            }
            // Print every check
            for (CheckResult c : out.checks()) {
                System.out.println((c.passed() ? "[✓] " : "[✗] ") + c.name()
                    + (c.message().isEmpty() ? "" : " — " + c.message()));
            }
            long failed = out.checks().stream().filter(c -> !c.passed()).count();
            if (failed > 0) {
                System.err.println("Vérifications échouées — aucun fichier écrit, numéro non consommé.");
                return 2;
            }
            if (dryRun) {
                System.out.println("(dry-run : aucun fichier écrit, numéro non consommé)");
                return 0;
            }
            Path dir = Path.of(outDir).resolve(mappingId);
            Files.createDirectories(dir);
            String base = out.sequenceDisplay().isBlank() ? "doc-" + System.currentTimeMillis()
                                                          : out.sequenceDisplay();
            Path docx = dir.resolve(base + ".docx");
            Files.write(docx, out.docxBytes());
            System.out.println("DOCX : " + docx.toAbsolutePath());
            if (out.pdfBytes() != null) {
                Path pdfPath = dir.resolve(base + ".pdf");
                Files.write(pdfPath, out.pdfBytes());
                System.out.println("PDF  : " + pdfPath.toAbsolutePath());
            } else {
                System.out.println("PDF  : indisponible (LibreOffice non détecté)");
            }
            return 0;
        } catch (IllegalArgumentException iae) {
            // read() threw — map French error from the mapping itself
            System.err.println(iae.getMessage());
            return 2;
        }
    }

    private static Map<String, String> parseOpts(String[] args) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if ("--dry-run".equals(a)) { m.put("--dry-run", "true"); continue; }
            if (a.startsWith("--set")) {
                // --set k=v
                String kv = i + 1 < args.length ? args[++i] : "";
                int eq = kv.indexOf('=');
                if (eq > 0) m.put("--set:" + kv.substring(0, eq), kv.substring(eq + 1));
                continue;
            }
            if (a.startsWith("--")) {
                String v = i + 1 < args.length ? args[++i] : "";
                m.put(a, v);
            }
        }
        return m;
    }

    private static String env(String key, String def) {
        String v = System.getenv(key);
        return v != null ? v : def;
    }

    private static void printUsage() {
        System.out.println("""
            Usage:
              docflow list
              docflow run --mapping <id> --in <path> [--set k=v]* [--out <dir>] [--dry-run]
            """);
    }
}
