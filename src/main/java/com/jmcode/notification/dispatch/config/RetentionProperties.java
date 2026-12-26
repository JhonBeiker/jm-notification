package com.jmcode.notification.dispatch.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Política de retención y purga programada para la tabla {@code notifications}.
 * Valores {@code <= 0} en {@code payloadDays} o {@code logDays} desactivan esa fase.
 */
@ConfigurationProperties(prefix = "notification.retention")
public record RetentionProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("0 0 3 * * *") String cron,
        @DefaultValue("7") int payloadDays,
        @DefaultValue("90") int logDays,
        @DefaultValue("500") int batchSize,
        @DefaultValue("20") int maxBatchesPerRun
) {
}
