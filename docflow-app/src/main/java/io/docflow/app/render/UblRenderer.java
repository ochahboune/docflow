package io.docflow.app.render;

import io.docflow.core.render.RecordRenderer;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Renders records as UBL 2.1 Invoice XML documents.
 * Produces one UBL Invoice per record, wrapped in a root element for multi-record output.
 */
public class UblRenderer implements RecordRenderer {

    @Override
    public String format() { return "ubl"; }

    @Override
    public String contentType() { return "application/xml"; }

    @Override
    public String fileExtension() { return "xml"; }

    @Override
    public byte[] render(List<Map<String, Object>> records) throws RenderException {
        try {
            var sb = new StringBuilder();
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");

            if (records.isEmpty()) {
                sb.append("<Invoices xmlns=\"urn:oasis:names:specification:ubl:schema:xsd:Invoice-2\"/>\n");
                return sb.toString().getBytes(StandardCharsets.UTF_8);
            }

            sb.append("<Invoices xmlns=\"urn:oasis:names:specification:ubl:schema:xsd:Invoice-2\"\n");
            sb.append("          xmlns:cbc=\"urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2\"\n");
            sb.append("          xmlns:cac=\"urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2\">\n");

            for (Map<String, Object> record : records) {
                sb.append("  <Invoice>\n");
                appendElement(sb, "    ", "cbc:ID",             record, "invoice_number", "INV-UNKNOWN");
                appendElement(sb, "    ", "cbc:IssueDate",      record, "date",            "1970-01-01");
                appendElement(sb, "    ", "cbc:InvoiceTypeCode", record, "invoice_type",   "380");
                appendElement(sb, "    ", "cbc:DocumentCurrencyCode", record, "currency",  "MAD");

                // Supplier
                sb.append("    <cac:AccountingSupplierParty>\n");
                sb.append("      <cac:Party>\n");
                sb.append("        <cac:PartyName>\n");
                appendElement(sb, "          ", "cbc:Name", record, "vendor_name", "");
                sb.append("        </cac:PartyName>\n");
                sb.append("        <cac:PartyTaxScheme>\n");
                appendElement(sb, "          ", "cbc:CompanyID", record, "vendor_ice", "");
                sb.append("        </cac:PartyTaxScheme>\n");
                sb.append("      </cac:Party>\n");
                sb.append("    </cac:AccountingSupplierParty>\n");

                // Customer
                sb.append("    <cac:AccountingCustomerParty>\n");
                sb.append("      <cac:Party>\n");
                sb.append("        <cac:PartyName>\n");
                appendElement(sb, "          ", "cbc:Name", record, "client_name", "");
                sb.append("        </cac:PartyName>\n");
                sb.append("        <cac:PartyTaxScheme>\n");
                appendElement(sb, "          ", "cbc:CompanyID", record, "client_ice", "");
                sb.append("        </cac:PartyTaxScheme>\n");
                sb.append("      </cac:Party>\n");
                sb.append("    </cac:AccountingCustomerParty>\n");

                // Monetary totals
                sb.append("    <cac:LegalMonetaryTotal>\n");
                appendElement(sb, "      ", "cbc:TaxExclusiveAmount", record, "subtotal", "0");
                appendElement(sb, "      ", "cbc:TaxInclusiveAmount", record, "total",    "0");
                appendElement(sb, "      ", "cbc:PayableAmount",      record, "total",    "0");
                sb.append("    </cac:LegalMonetaryTotal>\n");

                sb.append("  </Invoice>\n");
            }

            sb.append("</Invoices>\n");
            return sb.toString().getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RenderException("UBL rendering failed: " + e.getMessage(), e);
        }
    }

    private void appendElement(StringBuilder sb, String indent, String tag,
                                Map<String, Object> record, String field, String defaultVal) {
        Object val = record.get(field);
        String text = (val != null) ? escapeXml(val.toString()) : escapeXml(defaultVal);
        sb.append(indent).append("<").append(tag).append(">")
          .append(text)
          .append("</").append(tag).append(">\n");
    }

    private String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
