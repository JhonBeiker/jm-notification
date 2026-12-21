package com.jmcode.notification.security.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "notification.rate-limit")
public record RateLimitProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("120") int apiRequestsPerMinute,
        @DefaultValue("120") int apiBurst,
        @DefaultValue("20") int loginAttemptsPerMinute,
        @DefaultValue("20") int loginBurst
) {
}
