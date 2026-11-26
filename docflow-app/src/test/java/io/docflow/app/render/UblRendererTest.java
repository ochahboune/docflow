package io.docflow.app.render;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UblRendererTest {

    private final UblRenderer renderer = new UblRenderer();

    @Test
    void format_is_ubl() {
        assertThat(renderer.format()).isEqualTo("ubl");
        assertThat(renderer.contentType()).isEqualTo("application/xml");
        assertThat(renderer.fileExtension()).isEqualTo("xml");
    }

    @Test
    void empty_records_produces_empty_invoices_element() throws Exception {
        byte[] bytes = renderer.render(List.of());
        String xml = new String(bytes, StandardCharsets.UTF_8);
        assertThat(xml).contains("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        assertThat(xml).contains("<Invoices");
        assertThat(xml).doesNotContain("<Invoice>");
    }

    @Test
    void single_record_produces_invoice_with_fields() throws Exception {
        Map<String, Object> record = Map.of(
            "invoice_number", "INV-001",
            "date",           "2024-01-15",
            "vendor_name",    "ACME Corp",
            "vendor_ice",     "123456789000001",
            "client_name",    "Client SA",
            "client_ice",     "987654321000002",
            "subtotal",       "1000.00",
            "total",          "1200.00"
        );

        byte[] bytes = renderer.render(List.of(record));
        String xml = new String(bytes, StandardCharsets.UTF_8);

        assertThat(xml).contains("<cbc:ID>INV-001</cbc:ID>");
        assertThat(xml).contains("<cbc:IssueDate>2024-01-15</cbc:IssueDate>");
        assertThat(xml).contains("<cbc:Name>ACME Corp</cbc:Name>");
        assertThat(xml).contains("<cbc:CompanyID>123456789000001</cbc:CompanyID>");
        assertThat(xml).contains("<cbc:Name>Client SA</cbc:Name>");
        assertThat(xml).contains("<cbc:TaxExclusiveAmount>1000.00</cbc:TaxExclusiveAmount>");
        assertThat(xml).contains("<cbc:TaxInclusiveAmount>1200.00</cbc:TaxInclusiveAmount>");
        assertThat(xml).contains("<cbc:PayableAmount>1200.00</cbc:PayableAmount>");
    }

    @Test
    void multiple_records_wrapped_in_invoices_root() throws Exception {
        Map<String, Object> r1 = Map.of("invoice_number", "INV-001", "total", "100");
        Map<String, Object> r2 = Map.of("invoice_number", "INV-002", "total", "200");

        byte[] bytes = renderer.render(List.of(r1, r2));
        String xml = new String(bytes, StandardCharsets.UTF_8);

        long invoiceCount = xml.lines()
            .filter(l -> l.trim().equals("<Invoice>"))
            .count();
        assertThat(invoiceCount).isEqualTo(2);
        assertThat(xml).contains("<cbc:ID>INV-001</cbc:ID>");
        assertThat(xml).contains("<cbc:ID>INV-002</cbc:ID>");
        assertThat(xml).containsOnlyOnce("<Invoices ");
        assertThat(xml).containsOnlyOnce("</Invoices>");
    }

    @Test
    void xml_special_characters_are_escaped() throws Exception {
        Map<String, Object> record = Map.of(
            "vendor_name", "AT&T <Corp> \"Ltd\" 'Inc'"
        );

        byte[] bytes = renderer.render(List.of(record));
        String xml = new String(bytes, StandardCharsets.UTF_8);

        assertThat(xml).contains("AT&amp;T &lt;Corp&gt; &quot;Ltd&quot; &apos;Inc&apos;");
        assertThat(xml).doesNotContain("AT&T");
    }

    @Test
    void missing_fields_use_defaults() throws Exception {
        byte[] bytes = renderer.render(List.of(Map.of()));
        String xml = new String(bytes, StandardCharsets.UTF_8);

        assertThat(xml).contains("<cbc:ID>INV-UNKNOWN</cbc:ID>");
        assertThat(xml).contains("<cbc:IssueDate>1970-01-01</cbc:IssueDate>");
        assertThat(xml).contains("<cbc:DocumentCurrencyCode>MAD</cbc:DocumentCurrencyCode>");
    }

    @Test
    void output_has_ubl_namespace_declarations() throws Exception {
        byte[] bytes = renderer.render(List.of(Map.of("invoice_number", "X")));
        String xml = new String(bytes, StandardCharsets.UTF_8);

        assertThat(xml).contains("xmlns:cbc=\"urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2\"");
        assertThat(xml).contains("xmlns:cac=\"urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2\"");
    }
}
