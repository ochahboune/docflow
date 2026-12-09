package io.docflow.core.mapping;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.model.ProcessingPath;
import io.docflow.core.values.ValueParser;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts field values from document text using a MappingDefinition.
 * Uses anchor regex patterns to locate fields then position rules to get values.
 */
public class MappingExtractor {

    public ExtractionResult extract(MappingDefinition mapping, DocumentText document) {
        Map<String, FieldValue> fields = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        List<String> lines = document.lines();

        for (MappingField mf : mapping.getFields()) {
            FieldValue fv = extractField(mf, lines, warnings);
            fields.put(mf.name(), fv);
        }

        return new ExtractionResult(fields, warnings, ProcessingPath.MAPPING);
    }

    private FieldValue extractField(MappingField mf, List<String> lines,
                                     List<String> warnings) {
        if (mf.anchor() == null || mf.anchor().isBlank()) {
            warnings.add("field '" + mf.name() + "' has no anchor");
            return new FieldValue(mf.name(), null, null, 0);
        }

        Pattern anchorPat;
        try {
            anchorPat = Pattern.compile(mf.anchor(),
                Pattern.CASE_INSENSITIVE | Pattern.MULTILINE | Pattern.UNICODE_CHARACTER_CLASS);
        } catch (Exception e) {
            warnings.add("field '" + mf.name() + "' has invalid anchor pattern");
            return new FieldValue(mf.name(), null, null, 0);
        }

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            Matcher m = anchorPat.matcher(line);
            if (!m.find()) continue;

            int lineNo = i + 1;  // 1-based

            String rawText;
            // fullText is the complete source line for the value — tried first by valuePattern
            // so that patterns which include the anchor label (e.g. "Factuurnummer:\s*(\d+)")
            // match even though rawText has the label stripped away.
            String fullText;
            int valueLine;

            switch (mf.position()) {
                case SAME_LINE -> {
                    // Value is the text after the anchor on the same line.
                    // Strip leading label-separator chars (": ", "= ", "| ", etc.) left by the anchor.
                    rawText = stripLeadingSeparator(line.substring(m.end()).trim());
                    fullText = line;
                    valueLine = lineNo;
                }
                case NEXT_LINE -> {
                    if (i + 1 >= lines.size()) {
                        warnings.add("field '" + mf.name() + "': anchor on last line, no next line");
                        return new FieldValue(mf.name(), null, null, 0);
                    }
                    rawText = stopAtGapOrUrl(
                        stripLeadingSeparator(lines.get(i + 1).trim()));
                    fullText = lines.get(i + 1);
                    valueLine = lineNo + 1;
                }
                case BLOCK -> {
                    // Collect lines until an empty line or end of document
                    StringBuilder sb = new StringBuilder();
                    int j = i + 1;
                    while (j < lines.size() && !lines.get(j).isBlank()) {
                        sb.append(stopAtGapOrUrl(lines.get(j))).append("\n");
                        j++;
                    }
                    rawText = sb.toString().trim();
                    fullText = rawText;
                    valueLine = lineNo + 1;
                }
                default -> {
                    rawText = line.substring(m.end()).trim();
                    fullText = line;
                    valueLine = lineNo;
                }
            }

            // Apply value pattern if specified.
            // Try the stripped after-anchor text first (preserves existing behaviour for
            // value-only patterns).  If no match, retry on the full source line so that
            // patterns that explicitly include the anchor label also work.
            if (mf.valuePattern() != null && !mf.valuePattern().isBlank()) {
                try {
                    Pattern vpPat = Pattern.compile(mf.valuePattern());
                    String matched = tryValuePattern(vpPat, rawText);
                    if (matched == null && !fullText.equals(rawText)) {
                        matched = tryValuePattern(vpPat, fullText);
                    }
                    if (matched != null) {
                        rawText = matched;
                    } else {
                        warnings.add("field '" + mf.name() + "': value pattern did not match");
                        rawText = "";
                    }
                } catch (Exception e) {
                    warnings.add("field '" + mf.name() + "': invalid value pattern — " + e.getMessage());
                    rawText = "";
                }
            }

            if (rawText.isBlank()) {
                return new FieldValue(mf.name(), null, null, valueLine);
            }

            Object value = coerce(rawText, mf.valueType());
            return new FieldValue(mf.name(), value, rawText, valueLine);
        }

        // Anchor not found
        if (mf.required()) {
            warnings.add("required field '" + mf.name() + "' anchor not found");
        }
        return new FieldValue(mf.name(), null, null, 0);
    }

    private static String tryValuePattern(Pattern vpPat, String text) {
        Matcher vp = vpPat.matcher(text);
        if (!vp.find()) return null;
        String g = vp.groupCount() > 0 ? vp.group(1) : vp.group(0);
        return g != null ? g : "";
    }

    private static final Pattern LEADING_SEPARATOR =
        Pattern.compile("^[:\\=|.]+\\s*");

    // Gap (≥2 spaces) or URL signals that the meaningful value has ended
    private static final Pattern GAP_OR_URL = Pattern.compile(
        " {2,}|\\s+(?:https?://|www\\.)[^\\s]*");

    private static String stopAtGapOrUrl(String s) {
        if (s == null || s.isEmpty()) return s;
        java.util.regex.Matcher m = GAP_OR_URL.matcher(s);
        return m.find() ? s.substring(0, m.start()).trim() : s;
    }

    private static String stripLeadingSeparator(String s) {
        if (s == null || s.isEmpty()) return s;
        return LEADING_SEPARATOR.matcher(s).replaceFirst("");
    }

    private Object coerce(String raw, String type) {
        if (type == null) return raw;
        return switch (type.toLowerCase()) {
            case "number", "decimal", "amount" -> {
                BigDecimal bd = ValueParser.parseNumber(raw);
                yield bd != null ? bd : raw;
            }
            case "date" -> {
                String norm = ValueParser.normalizeDate(raw);
                yield norm != null ? norm : raw;
            }
            default -> raw;
        };
    }
}
