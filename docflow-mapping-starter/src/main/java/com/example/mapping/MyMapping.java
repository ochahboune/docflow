package com.example.mapping;

import io.docflow.api.*;
import io.docflow.api.doc.SourceDocument;

import java.util.List;

/**
 * Hand-written mapping logic. The target type {@link StarterTarget} is GENERATED
 * from {@code out/template.docx} + {@code out/B_exemple.docx} by
 * {@code docflow-codegen-maven-plugin} — never hand-edit it.
 *
 * <p>If you forget to pass a value to a tag the template requires, the record's
 * canonical constructor won't compile. If a {@code {{tag}}} in the template has
 * no field on the record (stale map), the Renderer fails at test time.</p>
 */
public final class MyMapping implements Mapping<SourceDto, StarterTarget> {

    @Override public String id()       { return "my-mapping"; }
    @Override public String name()     { return "Ma transformation"; }
    @Override public String template() { return "templates/my-template.docx"; }

    @Override
    public SourceDto read(SourceDocument a) {
        // TODO: pluck values from A — see SourceDocument's valueAfter/numberIn/dateIn.
        return new SourceDto(a.valueAfter("Client").orElse(""));
    }

    @Override
    public StarterTarget map(SourceDto s, Inputs in) {
        // TODO: build every field of StarterTarget. Compile error lists any you miss.
        // Example (adjust to your generated fields):
        //   return new StarterTarget(in.getOrDefault("numero", ""), s.client());
        throw new UnsupportedOperationException("implement map()");
    }

    @Override
    public List<CheckResult> checks(StarterTarget t) {
        return List.of(CheckResult.pass("placeholder"));
    }
}
