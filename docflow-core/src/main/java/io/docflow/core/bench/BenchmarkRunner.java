package io.docflow.core.bench;

import io.docflow.core.document.DocumentText;
import io.docflow.core.mapping.MappingDefinition;
import io.docflow.core.mapping.MappingExtractor;
import io.docflow.core.model.ExtractionResult;
import io.docflow.core.model.FieldValue;
import io.docflow.core.model.ProcessingPath;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Compares AI extraction vs mapping-based extraction on a sample corpus.
 *
 * Usage: BenchmarkRunner.run(corpus, mapping, aiExtractFn) → BenchmarkReport
 *
 * The AI extractor is passed as a lambda to keep this class free of Spring and
 * cloud SDK dependencies (docflow-core has no Spring dependency).
 */
public class BenchmarkRunner {

    public record BenchmarkReport(
        int totalDocuments,
        long mappingTotalMs,
        long aiTotalMs,
        int mappingFieldCount,
        int aiFieldCount,
        int documentsWhereMappingWins,
        int documentsWhereAiWins,
        int ties,
        List<DocumentResult> results
    ) {
        public double mappingAvgMs() {
            return totalDocuments == 0 ? 0 : (double) mappingTotalMs / totalDocuments;
        }

        public double aiAvgMs() {
            return totalDocuments == 0 ? 0 : (double) aiTotalMs / totalDocuments;
        }

        @Override
        public String toString() {
            return String.format(
                "BenchmarkReport{docs=%d, mapping=%.1fms avg (%d fields), " +
                "ai=%.1fms avg (%d fields), mapping_wins=%d, ai_wins=%d, ties=%d}",
                totalDocuments,
                mappingAvgMs(), mappingFieldCount,
                aiAvgMs(), aiFieldCount,
                documentsWhereMappingWins, documentsWhereAiWins, ties
            );
        }
    }

    public record DocumentResult(
        String documentId,
        int mappingFieldsExtracted,
        int aiFieldsExtracted,
        long mappingMs,
        long aiMs,
        ProcessingPath winner
    ) {}

    @FunctionalInterface
    public interface AiExtractFn {
        ExtractionResult extract(String anonymisedText);
    }

    private final MappingExtractor mappingExtractor = new MappingExtractor();

    /**
     * Run a benchmark comparing mapping extraction vs AI extraction on a corpus.
     *
     * @param corpus   list of (documentId, documentText) pairs
     * @param mapping  validated mapping definition used for mapping-based extraction
     * @param aiFn     function that calls AI extractor with anonymised text; may be null to skip AI
     */
    public BenchmarkReport run(List<Map.Entry<String, DocumentText>> corpus,
                               MappingDefinition mapping,
                               AiExtractFn aiFn) {
        List<DocumentResult> results = new ArrayList<>();
        long totalMappingMs = 0;
        long totalAiMs = 0;
        int totalMappingFields = 0;
        int totalAiFields = 0;
        int mappingWins = 0, aiWins = 0, ties = 0;

        for (Map.Entry<String, DocumentText> entry : corpus) {
            String docId = entry.getKey();
            DocumentText doc = entry.getValue();

            // --- mapping extraction ---
            Instant mappingStart = Instant.now();
            ExtractionResult mappingResult = mappingExtractor.extract(mapping, doc);
            long mappingMs = Duration.between(mappingStart, Instant.now()).toMillis();
            int mappingFields = countNonNull(mappingResult);

            // --- AI extraction (optional) ---
            long aiMs = 0;
            int aiFields = 0;
            if (aiFn != null) {
                Instant aiStart = Instant.now();
                try {
                    ExtractionResult aiResult = aiFn.extract(doc.fullText());
                    aiMs = Duration.between(aiStart, Instant.now()).toMillis();
                    aiFields = countNonNull(aiResult);
                } catch (Exception e) {
                    aiMs = Duration.between(aiStart, Instant.now()).toMillis();
                }
            }

            ProcessingPath winner;
            if (mappingFields > aiFields) {
                winner = ProcessingPath.MAPPING;
                mappingWins++;
            } else if (aiFields > mappingFields) {
                winner = ProcessingPath.AI;
                aiWins++;
            } else {
                winner = null;
                ties++;
            }

            results.add(new DocumentResult(docId, mappingFields, aiFields, mappingMs, aiMs, winner));
            totalMappingMs += mappingMs;
            totalAiMs += aiMs;
            totalMappingFields += mappingFields;
            totalAiFields += aiFields;
        }

        return new BenchmarkReport(
            corpus.size(),
            totalMappingMs,
            totalAiMs,
            totalMappingFields,
            totalAiFields,
            mappingWins,
            aiWins,
            ties,
            Collections.unmodifiableList(results)
        );
    }

    private int countNonNull(ExtractionResult result) {
        int count = 0;
        for (FieldValue fv : result.fields().values()) {
            if (fv != null && fv.rawText() != null && !fv.rawText().isBlank()) {
                count++;
            }
        }
        return count;
    }
}
