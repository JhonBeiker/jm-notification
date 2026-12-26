package com.jmcode.notification.config;

import com.jmcode.notification.dispatch.config.CircuitBreakerProperties;
import com.jmcode.notification.dispatch.config.RetentionProperties;
import com.jmcode.notification.dispatch.config.WebhookProperties;
import com.jmcode.notification.security.config.AuthProperties;
import com.jmcode.notification.security.config.CorsProperties;
import com.jmcode.notification.security.config.RateLimitProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * No se declara aquí ningún {@code RestClient.Builder} ni {@code ObjectMapper}:
 * ambos los autoconfigura Spring Boot. Declararlos a mano desactivaba la
 * autoconfiguración (los beans de Boot son {@code @ConditionalOnMissingBean}) y
 * con ella los timeouts de {@code spring.http.clients} y los módulos Jackson.
 */
@Configuration
@EnableScheduling
@EnableConfigurationProperties({
        NotificationProperties.class,
        AuthProperties.class,
        RateLimitProperties.class,
        CorsProperties.class,
        RetentionProperties.class,
        CircuitBreakerProperties.class,
        WebhookProperties.class
})
public class AppConfig {
}
