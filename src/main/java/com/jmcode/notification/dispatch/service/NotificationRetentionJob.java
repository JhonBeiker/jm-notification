package com.jmcode.notification.dispatch.service;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Job programado que aplica la política de retención sobre {@code notifications}.
 * Desactivable mediante {@code notification.retention.enabled=false}.
 */
@Component
@ConditionalOnProperty(name = "notification.retention.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class NotificationRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(NotificationRetentionJob.class);

    private final NotificationRetentionService retentionService;

    @Scheduled(cron = "${notification.retention.cron:0 0 3 * * *}", zone = "UTC")
    public void run() {
        try {
            retentionService.purgeExpired();
        } catch (Exception ex) {
            log.error("Error executing scheduled notification retention purge", ex);
        }
    }
}
