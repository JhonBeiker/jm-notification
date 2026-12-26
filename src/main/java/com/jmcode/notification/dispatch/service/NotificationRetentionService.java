package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.dispatch.config.RetentionProperties;
import com.jmcode.notification.dispatch.repository.NotificationLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Ejecuta la política de retención sobre {@code notifications} en lotes acotados (una
 * transacción corta por lote) para evitar bloqueos prolongados en la tabla.
 */
@Service
public class NotificationRetentionService {

    private static final Logger log = LoggerFactory.getLogger(NotificationRetentionService.class);

    static final Set<NotificationStatus> TERMINAL_STATUSES = EnumSet.of(
            NotificationStatus.SENT,
            NotificationStatus.FAILED,
            NotificationStatus.SKIPPED
    );

    private final NotificationLogRepository repository;
    private final RetentionProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Autowired
    public NotificationRetentionService(
            NotificationLogRepository repository,
            RetentionProperties properties,
            TransactionTemplate transactionTemplate
    ) {
        this(repository, properties, transactionTemplate, Clock.systemUTC());
    }

    NotificationRetentionService(
            NotificationLogRepository repository,
            RetentionProperties properties,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.repository = repository;
        this.properties = properties;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    public RetentionRunResult purgeExpired() {
        int batchSize = Math.max(1, properties.batchSize());
        int maxBatches = Math.max(1, properties.maxBatchesPerRun());
        Instant now = Instant.now(clock);

        int payloadsCleared = properties.payloadDays() > 0
                ? clearExpiredPayloads(now.minus(properties.payloadDays(), ChronoUnit.DAYS), batchSize, maxBatches)
                : 0;
        int logsDeleted = properties.logDays() > 0
                ? deleteExpiredLogs(now.minus(properties.logDays(), ChronoUnit.DAYS), batchSize, maxBatches)
                : 0;

        if (payloadsCleared > 0 || logsDeleted > 0) {
            log.info("Notification retention purge completed: payloadsCleared={}, logsDeleted={}",
                    payloadsCleared, logsDeleted);
        }
        return new RetentionRunResult(payloadsCleared, logsDeleted);
    }

    private int clearExpiredPayloads(Instant cutoff, int batchSize, int maxBatches) {
        int total = 0;
        for (int batch = 0; batch < maxBatches; batch++) {
            Integer cleared = transactionTemplate.execute(status -> {
                List<Long> ids = repository.findIdsWithExpiredPayload(
                        NotificationStatus.FAILED, cutoff, PageRequest.of(0, batchSize));
                if (ids.isEmpty()) {
                    return 0;
                }
                return repository.clearPayloadByIds(ids);
            });
            int count = cleared == null ? 0 : cleared;
            total += count;
            if (count < batchSize) {
                break;
            }
        }
        return total;
    }

    private int deleteExpiredLogs(Instant cutoff, int batchSize, int maxBatches) {
        int total = 0;
        for (int batch = 0; batch < maxBatches; batch++) {
            Integer deleted = transactionTemplate.execute(status -> {
                List<Long> ids = repository.findIdsByStatusInAndCreatedAtBefore(
                        TERMINAL_STATUSES, cutoff, PageRequest.of(0, batchSize));
                if (ids.isEmpty()) {
                    return 0;
                }
                return repository.deleteByIdIn(ids);
            });
            int count = deleted == null ? 0 : deleted;
            total += count;
            if (count < batchSize) {
                break;
            }
        }
        return total;
    }

    public record RetentionRunResult(int payloadsCleared, int logsDeleted) {
    }
}
