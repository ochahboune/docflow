package io.docflow.core.layout;

import io.docflow.core.document.DocumentText;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Identifies which layout a document belongs to by extracting its identity key.
 *
 * Identity rules:
 *   - "ice"        : find a 15-digit number NOT preceded by a buyer-role label
 *   - "field:<n>"  : extract the value of a named field from the extraction result
 *   - "pattern:<r>": apply a regex and return the first capture group
 *   - "label:<lbl>": find the value following a label keyword on the same line
 */
public class LayoutIdentifier {

    // ICE: 15-digit number, not following buyer-role keywords
    private static final Pattern ICE_PATTERN = Pattern.compile("\\b(\\d{15})\\b");
    private static final Pattern BUYER_LABEL = Pattern.compile(
        "(?i)(?:client|buyer|acheteur|destinataire|bill[-\\s]?to|factur[eé]\\s+[àa])");

    private final String rule;   // e.g. "ice", "pattern:(\\d{15})", "label:ICE:"

    public LayoutIdentifier(String rule) {
        this.rule = rule != null ? rule : "ice";
    }

    public Optional<String> identify(DocumentText document) {
        String text = document.fullText();
        return switch (rule.toLowerCase()) {
            case "ice" -> findVendorIce(document);
            default -> {
                if (rule.startsWith("pattern:")) {
                    String regex = rule.substring(8).trim();
                    yield regex.isEmpty() ? Optional.empty() : applyPattern(text, regex);
                } else if (rule.startsWith("label:")) {
                    String label = rule.substring(6).trim();
                    yield label.isEmpty() ? Optional.empty() : findByLabel(text, label);
                }
                yield Optional.empty();
            }
        };
    }

    private Optional<String> findVendorIce(DocumentText document) {
        for (int i = 0; i < document.lineCount(); i++) {
            String line = document.line(i + 1);
            // Skip lines with buyer-role labels
            if (BUYER_LABEL.matcher(line).find()) continue;
            Matcher m = ICE_PATTERN.matcher(line);
            if (m.find()) return Optional.of(m.group(1));
        }
        return Optional.empty();
    }

    private Optional<String> applyPattern(String text, String regex) {
        try {
            Matcher m = Pattern.compile(regex).matcher(text);
            if (m.find()) {
                return Optional.of(m.groupCount() > 0 ? m.group(1) : m.group());
            }
        } catch (Exception ignored) {}
        return Optional.empty();
    }

    private Optional<String> findByLabel(String text, String label) {
        for (String line : text.split("\n")) {
            int idx = line.toLowerCase().indexOf(label.toLowerCase());
            if (idx >= 0) {
                String after = line.substring(idx + label.length()).trim();
                // Take the first token
                String[] parts = after.split("\\s+");
                if (parts.length > 0 && !parts[0].isBlank()) {
                    return Optional.of(parts[0]);
                }
            }
        }
        return Optional.empty();
    }
}
