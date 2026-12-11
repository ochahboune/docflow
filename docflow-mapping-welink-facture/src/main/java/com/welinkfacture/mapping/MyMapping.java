package com.example.mapping;

import io.docflow.api.*;
import io.docflow.api.doc.SourceDocument;

import java.util.List;

/** Ton mapping. */
public final class MyMapping implements Mapping<SourceDto, TargetDto> {

    @Override public String id()       { return "my-mapping"; }
    @Override public String name()     { return "Ma transformation"; }
    @Override public String template() { return "templates/my-template.docx"; }

    @Override
    public SourceDto read(SourceDocument a) {
        // TODO: pluck values from A
        return new SourceDto(a.valueAfter("Client").orElse(""));
    }

    @Override
    public TargetDto map(SourceDto s, Inputs in) {
        return new TargetDto(in.getOrDefault("numero", ""), s.client());
    }

    @Override
    public List<CheckResult> checks(TargetDto t) {
        return List.of(
            t.client() != null && !t.client().isBlank()
                ? CheckResult.pass("client_present")
                : CheckResult.fail("client_present", "Client manquant")
        );
    }
}
