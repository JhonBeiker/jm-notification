package com.jmcode.notification.dispatch;

import com.jmcode.notification.common.web.RequestIdFilter;
import com.jmcode.notification.security.entity.AdminUser;
import com.jmcode.notification.security.model.Role;
import com.jmcode.notification.security.repository.AdminUserRepository;
import com.jmcode.notification.security.service.JwtService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.blankOrNullString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "notification.email.enabled=false",
        "notification.telegram.enabled=false",
        "notification.whatsapp.enabled=false",
        "notification.queue.worker-enabled=false",
        "management.prometheus.metrics.export.enabled=true",
        "notification.auth.admin-email=obs-admin@jmcode.local",
        "notification.auth.admin-password=TestPassword!2026",
        "notification.auth.jwt-secret=observability-test-secret-32-char",
        "notification.email.password-encryption-key=dGVzdC1rZXktMzItYnl0ZXMtZm9yLWFlcy1nY20hISE=",
        "spring.datasource.url=jdbc:h2:mem:jm-notification-obs;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class ObservabilityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private JwtService jwtService;

    @Test
    @DisplayName("todas las respuestas incluyen X-Request-Id (generado o propagado)")
    void returnsRequestIdHeaderOnEveryResponse() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().string(RequestIdFilter.HEADER, not(blankOrNullString())));

        mockMvc.perform(get("/actuator/health")
                        .header(RequestIdFilter.HEADER, "trace-req-12345"))
                .andExpect(status().isOk())
                .andExpect(header().string(RequestIdFilter.HEADER, "trace-req-12345"));
    }

    @Test
    @DisplayName("endpoints de métricas/prometheus están protegidos para SUPER_ADMIN y exponen métricas de negocio y health indicator")
    void protectsMetricsAndExposesBusinessMetricsAndQueueHealth() throws Exception {
        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized());

        AdminUser superAdmin = adminUserRepository.findByEmailIgnoreCase("obs-admin@jmcode.local").orElseThrow();
        String token = jwtService.issue(superAdmin.getId(), superAdmin.getEmail(), Role.SUPER_ADMIN, null);

        mockMvc.perform(get("/actuator/health")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.notificationQueue.status").value("UP"))
                .andExpect(jsonPath("$.components.notificationQueue.details.queued").value(0));

        mockMvc.perform(get("/actuator/metrics/notification.queue.size")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("notification.queue.size"));

        mockMvc.perform(get("/actuator/prometheus")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("notification_queue_size")));
    }
}
