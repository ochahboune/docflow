package io.docflow.core.layout;

import io.docflow.core.document.DocumentText;
import io.docflow.core.mapping.MappingField;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Computes a label fingerprint (set of normalised label strings) for a document or a mapping,
 * and measures similarity via Jaccard coefficient.
 *
 * <p>Used as the fallback identity mechanism when layouts carry no explicit identityKey:
 * a document is routed to the layout whose anchor labels best overlap with the document's
 * own colon-delimited labels (threshold default 0.8).
 */
public class LabelFingerprint {

    public static final double DEFAULT_THRESHOLD = 0.8;

    private LabelFingerprint() {}

    /**
     * Extracts label strings from a document by scanning every line for the pattern
     * {@code <label>: <value>} and collecting the normalised label part (before the
     * first colon, lowercase, trimmed).  Lines that start with a digit or contain
     * only punctuation are skipped.
     */
    public static Set<String> fromDocument(DocumentText doc) {
        Set<String> labels = new LinkedHashSet<>();
        for (int i = 1; i <= doc.lineCount(); i++) {
            String line = doc.line(i).trim();
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String candidate = line.substring(0, colon).trim();
            String label = candidate.toLowerCase(Locale.ROOT);
            if (!label.isBlank() && Character.isLetter(label.charAt(0)) && label.length() <= 60) {
                labels.add(label);
            }
        }
        return Set.copyOf(labels);
    }

    /**
     * Derives label strings from a mapping's anchor regexes.
     * For an anchor like {@code ^Vendor:} the extracted label is {@code "vendor"}.
     * Regex meta-characters in the label portion are stripped before normalising.
     */
    public static Set<String> fromAnchors(List<MappingField> fields) {
        Set<String> labels = new LinkedHashSet<>();
        for (MappingField f : fields) {
            String anchor = f.anchor();
            if (anchor == null) continue;
            String stripped = anchor.startsWith("^") ? anchor.substring(1) : anchor;
            int colon = stripped.indexOf(':');
            if (colon <= 0) continue;
            String label = stripped.substring(0, colon)
                // \s* and similar escaped whitespace sequences → single space
                .replaceAll("\\\\[sStTdDwW][*+?]?", " ")
                // remaining regex meta-characters
                .replaceAll("[\\^$\\[\\](){}*+?\\\\|.]", "")
                .replaceAll("\\s+", " ")
                .trim()
                .toLowerCase(Locale.ROOT);
            if (!label.isBlank() && Character.isLetter(label.charAt(0))) {
                labels.add(label);
            }
        }
        return Set.copyOf(labels);
    }

    /**
     * Jaccard similarity: |A ∩ B| / |A ∪ B|.
     * Returns 1.0 when both sets are empty (vacuously identical).
     */
    public static double jaccardSimilarity(Set<String> a, Set<String> b) {
        if (a.isEmpty() && b.isEmpty()) return 1.0;
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        long intersection = a.stream().filter(b::contains).count();
        long union = (long) a.size() + b.size() - intersection;
        return (double) intersection / union;
    }

    /** Returns true when {@code jaccardSimilarity(anchors, docLabels) >= threshold}. */
    public static boolean matches(Set<String> anchors, Set<String> docLabels, double threshold) {
        return jaccardSimilarity(anchors, docLabels) >= threshold;
    }
}
