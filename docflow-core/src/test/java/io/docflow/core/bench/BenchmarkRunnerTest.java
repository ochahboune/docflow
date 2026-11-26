package io.docflow.core.bench;

import io.docflow.core.document.DocumentText;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.mapping.MappingField;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.model.ProcessingPath;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BenchmarkRunnerTest {

    private static DocumentText doc(String text) {
        return DocumentText.of(text, DocumentText.TextSource.TEXT_LAYER, 1);
    }

    private static MappingDefinition totalMapping() {
        MappingField field = new MappingField(
            "total", "Total[:\\s]+", MappingField.PositionRule.SAME_LINE, null, "number", true);
        return new MappingDefinition("ICE001", "ACME", List.of(field), null);
    }

    @Test
    void benchmark_with_mapping_only_produces_report() {
        List<Map.Entry<String, DocumentText>> corpus = new ArrayList<>();
        corpus.add(Map.entry("doc1", doc("Total: 1200,00 DH")));
        corpus.add(Map.entry("doc2", doc("Total: 850,00 DH")));

        BenchmarkRunner runner = new BenchmarkRunner();
        BenchmarkRunner.BenchmarkReport report = runner.run(corpus, totalMapping(), null);

        assertThat(report.totalDocuments()).isEqualTo(2);
        assertThat(report.mappingFieldCount()).isGreaterThan(0);
        assertThat(report.results()).hasSize(2);
        assertThat(report.mappingAvgMs()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void benchmark_mapping_wins_when_ai_returns_fewer_fields() {
        List<Map.Entry<String, DocumentText>> corpus = new ArrayList<>();
        corpus.add(Map.entry("doc1", doc("Total: 1200,00 DH")));

        // AI extractor returns nothing
        BenchmarkRunner.AiExtractFn emptyAi =
            text -> new ExtractionResult(Map.of(), List.of(), ProcessingPath.AI);

        BenchmarkRunner runner = new BenchmarkRunner();
        BenchmarkRunner.BenchmarkReport report = runner.run(corpus, totalMapping(), emptyAi);

        assertThat(report.documentsWhereMappingWins()).isEqualTo(1);
        assertThat(report.documentsWhereAiWins()).isEqualTo(0);
    }

    @Test
    void benchmark_ai_wins_when_mapping_returns_fewer_fields() {
        List<Map.Entry<String, DocumentText>> corpus = new ArrayList<>();
        corpus.add(Map.entry("doc1", doc("garbled text no anchor")));

        // AI extractor finds something mapping can't
        BenchmarkRunner.AiExtractFn richAi = text -> new ExtractionResult(
            Map.of("total", new FieldValue("total", "1200", "1200", 1),
                   "vendor", new FieldValue("vendor", "ACME", "ACME", 2)),
            List.of(),
            ProcessingPath.AI
        );

        BenchmarkRunner runner = new BenchmarkRunner();
        BenchmarkRunner.BenchmarkReport report = runner.run(corpus, totalMapping(), richAi);

        assertThat(report.documentsWhereAiWins()).isEqualTo(1);
        assertThat(report.documentsWhereMappingWins()).isEqualTo(0);
    }

    @Test
    void benchmark_tie_when_both_extract_same_field_count() {
        List<Map.Entry<String, DocumentText>> corpus = new ArrayList<>();
        corpus.add(Map.entry("doc1", doc("Total: 1200,00 DH")));

        // AI returns same 1 field
        BenchmarkRunner.AiExtractFn sameAi = text -> new ExtractionResult(
            Map.of("total", new FieldValue("total", "1200", "1200", 1)),
            List.of(),
            ProcessingPath.AI
        );

        BenchmarkRunner runner = new BenchmarkRunner();
        BenchmarkRunner.BenchmarkReport report = runner.run(corpus, totalMapping(), sameAi);

        assertThat(report.ties()).isEqualTo(1);
        assertThat(report.documentsWhereMappingWins()).isEqualTo(0);
        assertThat(report.documentsWhereAiWins()).isEqualTo(0);
    }

    @Test
    void benchmark_report_tostring_includes_averages() {
        List<Map.Entry<String, DocumentText>> corpus = new ArrayList<>();
        corpus.add(Map.entry("doc1", doc("Total: 1200,00 DH")));

        BenchmarkRunner runner = new BenchmarkRunner();
        BenchmarkRunner.BenchmarkReport report = runner.run(corpus, totalMapping(), null);

        String s = report.toString();
        assertThat(s).contains("docs=1");
        assertThat(s).contains("mapping=");
        assertThat(s).contains("ai=");
    }
}
