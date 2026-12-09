package io.docflow.app.storage.service;

import io.docflow.app.storage.entity.MappingEntity;
import io.docflow.app.storage.repository.LayoutRepository;
import io.docflow.app.storage.repository.MappingRepository;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Single source of truth for a transformation's effective mapping state.
 * Priority: VALIDATED > DRAFT (no failures) > DRAFT (with failures) > NEEDS_AI > NONE
 * This ensures the project-list badge and the transformation-page badge always agree.
 */
@Service
public class TransformationStatusService {

    private final LayoutRepository layoutRepository;
    private final MappingRepository mappingRepository;

    public TransformationStatusService(LayoutRepository layoutRepository,
                                       MappingRepository mappingRepository) {
        this.layoutRepository = layoutRepository;
        this.mappingRepository = mappingRepository;
    }

    public String currentStatus(Long transformationId) {
        List<MappingEntity> mappings = layoutRepository.findByTransformationId(transformationId)
            .stream()
            .flatMap(l -> mappingRepository.findByLayoutId(l.getId()).stream())
            .toList();

        if (mappings.isEmpty()) return "NONE";

        if (mappings.stream().anyMatch(m -> "VALIDATED".equals(m.getState()))) return "VALIDATED";
        if (mappings.stream().anyMatch(m -> "READY_FOR_VALIDATION".equals(m.getState()))) return "READY_FOR_VALIDATION";
        if (mappings.stream().anyMatch(m -> isDraftClean(m))) return "DRAFT";
        if (mappings.stream().anyMatch(m -> "DRAFT".equals(m.getState()))) return "DRAFT";
        if (mappings.stream().anyMatch(m -> "NEEDS_AI".equals(m.getState()))) return "NEEDS_AI";
        return "NONE";
    }

    private boolean isDraftClean(MappingEntity m) {
        return "DRAFT".equals(m.getState())
            && (m.getFailingFields() == null || m.getFailingFields().isBlank());
    }
}
