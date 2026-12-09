package io.docflow.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.core.legacy.anonymise.Anonymiser;
import io.docflow.core.legacy.anonymise.AnonymisedText;
import io.docflow.core.document.DocumentText;
import io.docflow.core.document.PdfTextExtractor;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

/**
 * Extracts text from a document and prints the anonymised form + leak-test result.
 * Useful for verifying anonymisation before submitting to an AI API.
 */
@Command(
    name = "check",
    description = "Extract text from a document file and run the anonymisation leak test",
    mixinStandardHelpOptions = true
)
public class CheckCommand implements Runnable {

    @Parameters(index = "0", description = "PDF or text file to check")
    private File file;

    @Option(names = {"--show-text"}, description = "Print the extracted text")
    private boolean showText;

    @Option(names = {"--show-anonymised"}, description = "Print the anonymised text")
    private boolean showAnonymised;

    @Override
    public void run() {
        if (!file.exists()) {
            System.err.println("File not found: " + file);
            return;
        }

        try {
            DocumentText doc = extractText(file);
            System.out.println("File     : " + file.getName());
            System.out.println("Source   : " + doc.source());
            System.out.println("Pages    : " + doc.pageCount());
            System.out.println("Lines    : " + doc.lines().size());
            System.out.println("Sane     : " + doc.isSane(200));

            if (showText) {
                System.out.println("\n--- Extracted text ---");
                doc.lines().forEach(System.out::println);
            }

            Anonymiser anon = new Anonymiser();
            AnonymisedText at = anon.anonymise(String.join("\n", doc.lines()));
            boolean leak = Anonymiser.hasLeak(at.text(), java.util.Set.of());

            System.out.println("\nAnonymiser tokens: " + at.tokenMap().size());
            at.tokenMap().forEach((token, original) ->
                System.out.printf("  %-12s = %s%n", token, shorten(original, 40)));

            System.out.println("Leak test: " + (leak ? "FAIL — protected pattern found in anonymised text" : "PASS"));

            if (showAnonymised) {
                System.out.println("\n--- Anonymised text ---");
                System.out.println(at.text());
            }

        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
        }
    }

    private DocumentText extractText(File f) throws Exception {
        String name = f.getName().toLowerCase();
        if (name.endsWith(".pdf")) {
            DocumentText dt = PdfTextExtractor.extract(f);
            if (dt == null) {
                System.out.println("Warning: PDF text layer failed sanity check (may need OCR)");
                // Fall back: load raw text
                String raw = PdfTextExtractor.extractRaw(f);
                return DocumentText.of(raw, DocumentText.TextSource.TEXT_LAYER, 1);
            }
            return dt;
        }
        // Plain text file
        List<String> lines = Files.readAllLines(f.toPath());
        return new DocumentText(lines, DocumentText.TextSource.TEXT_LAYER, 1);
    }

    private String shorten(String s, int max) {
        if (s == null) return "";
        s = s.replace('\n', ' ').trim();
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }
}
