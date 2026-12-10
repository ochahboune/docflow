package com.example.mapping;

import io.docflow.api.Inputs;
import io.docflow.api.doc.DocumentImpl;
import io.docflow.api.doc.SourceDocument;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MappingTest {

    @Test void readsClient() {
        SourceDocument a = new DocumentImpl(List.of("Client : Acme SARL"),
            List.of(), Locale.forLanguageTag("fr-MA"));
        MyMapping m = new MyMapping();
        TargetDto t = m.map(m.read(a), Inputs.of(Map.of("numero", "DOC-2026-0001")));
        assertThat(t.client()).isEqualTo("Acme SARL");
        assertThat(t.numero()).isEqualTo("DOC-2026-0001");
        assertThat(m.checks(t)).allMatch(c -> c.passed());
    }
}
