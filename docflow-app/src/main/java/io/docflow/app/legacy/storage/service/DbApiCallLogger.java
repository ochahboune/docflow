package io.docflow.app.legacy.storage.service;

import io.docflow.app.storage.entity.ApiCallLogEntity;
import io.docflow.app.storage.repository.ApiCallLogRepository;
import io.docflow.core.legacy.ai.ApiCallLog;
import io.docflow.core.legacy.ai.ApiCallLogger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Service
public class DbApiCallLogger implements ApiCallLogger {

    private final ApiCallLogRepository repository;

    // Per-token rates (USD) — read from application.properties; no hardcoded values here
    private final BigDecimal haikuInput;
    private final BigDecimal haikuOutput;
    private final BigDecimal sonnetInput;
    private final BigDecimal sonnetOutput;
    private final BigDecimal opusInput;
    private final BigDecimal opusOutput;

    public DbApiCallLogger(
            ApiCallLogRepository repository,
            @Value("${docflow.claude.price.haiku.input:0.0000008}")   BigDecimal haikuInput,
            @Value("${docflow.claude.price.haiku.output:0.000004}")   BigDecimal haikuOutput,
            @Value("${docflow.claude.price.sonnet.input:0.000003}")   BigDecimal sonnetInput,
            @Value("${docflow.claude.price.sonnet.output:0.000015}")  BigDecimal sonnetOutput,
            @Value("${docflow.claude.price.opus.input:0.000015}")     BigDecimal opusInput,
            @Value("${docflow.claude.price.opus.output:0.000075}")    BigDecimal opusOutput) {
        this.repository    = repository;
        this.haikuInput    = haikuInput;
        this.haikuOutput   = haikuOutput;
        this.sonnetInput   = sonnetInput;
        this.sonnetOutput  = sonnetOutput;
        this.opusInput     = opusInput;
        this.opusOutput    = opusOutput;
    }

    @Override
    public void log(ApiCallLog entry) {
        BigDecimal cost = entry.costUsd() != null && entry.costUsd().compareTo(BigDecimal.ZERO) > 0
                ? entry.costUsd()
                : computeCost(entry.model(), entry.promptTokens(), entry.outputTokens());

        ApiCallLogEntity entity = new ApiCallLogEntity();
        entity.setPurpose(truncate(entry.purpose(), 100));
        entity.setService(truncate(entry.service(), 50));
        entity.setModel(truncate(entry.model(), 100));
        entity.setPromptTokens(entry.promptTokens());
        entity.setOutputTokens(entry.outputTokens());
        entity.setCostUsd(cost);
        entity.setPayloadJson(entry.anonymisedPayload());
        entity.setCalledAt(entry.calledAt() != null
                ? LocalDateTime.ofInstant(entry.calledAt(), ZoneOffset.UTC)
                : LocalDateTime.now());
        repository.save(entity);
    }

    private BigDecimal computeCost(String model, int inputTokens, int outputTokens) {
        String m = model != null ? model.toLowerCase() : "";
        BigDecimal inRate, outRate;
        if (m.contains("haiku")) {
            inRate = haikuInput;  outRate = haikuOutput;
        } else if (m.contains("opus")) {
            inRate = opusInput;   outRate = opusOutput;
        } else {
            inRate = sonnetInput; outRate = sonnetOutput;
        }
        return inRate.multiply(BigDecimal.valueOf(inputTokens))
               .add(outRate.multiply(BigDecimal.valueOf(outputTokens)));
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
