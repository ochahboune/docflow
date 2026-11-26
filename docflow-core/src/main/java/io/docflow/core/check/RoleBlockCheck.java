package io.docflow.core.check;

import io.docflow.core.document.DocumentText;
import io.docflow.core.model.CheckResult;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Verifies that a buyer-role field (client_ice, bill_to, client) is cited
 * within a buyer-labelled section of the document.
 *
 * Also enforces rule 2: vendor_ice != client_ice.
 * And rule 1: extracted client_ice matches the known client ICE if provided.
 */
public class RoleBlockCheck implements Check {

    private static final Pattern BUYER_ROLE_RE = Pattern.compile(
        "(?i)(?:factur[eé]|bill[-\\s]?to|destinataire|client|acheteur|buyer|" +
        "vendu[\\s]+à|sold[-\\s]?to|ship[-\\s]?to)",
        Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern SELLER_ROLE_RE = Pattern.compile(
        "(?i)(?:vendor|vendeur|fournisseur|émetteur|emetteur|issuer|seller|" +
        "de la part de|from|société|company)",
        Pattern.UNICODE_CHARACTER_CLASS);

    private static final Set<String> BUYER_ROLE_FIELDS =
        Set.of("client_ice", "bill_to", "client");

    private static final int LOOKAHEAD_LINES = 6;

    private final String id;
    private final String knownClientIce;  // nullable

    public RoleBlockCheck(String id, String knownClientIce) {
        this.id = id;
        this.knownClientIce = knownClientIce;
    }

    public RoleBlockCheck(String id) { this(id, null); }

    @Override
    public String id() { return id; }

    @Override
    public CheckResult evaluate(ExtractionResult extraction, DocumentText document) {
        // Rule 2: vendor_ice != client_ice
        FieldValue vendorIceFv  = extraction.get("vendor_ice");
        FieldValue clientIceFv  = extraction.get("client_ice");

        String vendorIce = vendorIceFv != null ? vendorIceFv.asString() : null;
        String clientIce = clientIceFv != null ? clientIceFv.asString() : null;

        if (vendorIce != null && clientIce != null && vendorIce.equals(clientIce)) {
            return CheckResult.fail(id,
                String.format("vendor_ice and client_ice are identical (%s) — possible swap",
                    vendorIce));
        }

        // Rule 1: known client ICE mismatch
        if (knownClientIce != null && clientIce != null
                && !knownClientIce.equals(clientIce)) {
            return CheckResult.fail(id,
                String.format("client_ice '%s' does not match known client '%s'",
                    clientIce, knownClientIce));
        }
        // Rule 1b: vendor_ice must not equal known client ICE
        if (knownClientIce != null && vendorIce != null
                && knownClientIce.equals(vendorIce)) {
            return CheckResult.fail(id,
                String.format("vendor_ice '%s' matches known client ICE — possible swap",
                    vendorIce));
        }

        // Role check: buyer-role fields must be cited in a buyer block
        for (String fieldName : BUYER_ROLE_FIELDS) {
            FieldValue fv = extraction.get(fieldName);
            if (fv == null || fv.value() == null) continue;

            if (!fv.isGrounded()) {
                // Not cited — cannot confirm buyer-role context
                return CheckResult.fail(id,
                    String.format("field '%s' has no line citation — party-role unverifiable",
                        fieldName));
            }

            if (!inBuyerBlock(fv.lineNo(), document)) {
                return CheckResult.fail(id,
                    String.format("field '%s' (line %d: '%s') is not within a buyer section",
                        fieldName, fv.lineNo(), document.line(fv.lineNo())));
            }
        }
        return CheckResult.pass(id);
    }

    private boolean inBuyerBlock(int lineNo, DocumentText document) {
        // Check the cited line and up to LOOKAHEAD_LINES before it for buyer keywords
        int start = Math.max(1, lineNo - LOOKAHEAD_LINES);
        for (int i = lineNo; i >= start; i--) {
            String line = document.line(i);
            if (line.isBlank()) {
                // Empty line = block boundary: stop looking back
                if (i < lineNo) break;
                continue;
            }
            if (BUYER_ROLE_RE.matcher(line).find()) return true;
            if (SELLER_ROLE_RE.matcher(line).find()) return false;
        }
        return false;
    }
}
