package com.jmcode.notification.security;

import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.company.repository.CompanyRepository;
import com.jmcode.notification.dispatch.dto.BulkNotificationRequestDto;
import com.jmcode.notification.security.filter.ApiKeyAuthFilter;
import com.jmcode.notification.security.filter.RateLimitFilter;
import com.jmcode.notification.security.service.ApiClientService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
        "notification.rate-limit.enabled=true",
        "notification.rate-limit.api-requests-per-minute=3",
        "notification.rate-limit.api-burst=3",
        "notification.rate-limit.login-attempts-per-minute=2",
        "notification.rate-limit.login-burst=2",
        "notification.auth.admin-email=super@ratelimit.local",
        "notification.auth.admin-password=TestPassword!2026",
        "notification.auth.jwt-secret=rate-limit-integration-test-secret-32",
        "notification.email.password-encryption-key=dGVzdC1rZXktMzItYnl0ZXMtZm9yLWFlcy1nY20hISE=",
        "spring.datasource.url=jdbc:h2:mem:jm-notification-ratelimit;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class RateLimitAndValidationIntegrationTest {

    private static boolean seeded;
    private static String apiKeyA;
    private static String apiKeyB;
    private static String apiKeyValidation;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CompanyRepository companyRepository;

    @Autowired
    private ApiClientService apiClientService;

    @BeforeEach
    void setUp() {
        if (!seeded) {
            Company companyA = createCompany("rl-a", "RateLimit A");
            Company companyB = createCompany("rl-b", "RateLimit B");
            Company companyVal = createCompany("rl-val", "RateLimit Validation");
            apiKeyA = apiClientService.create("client-a", "a@example.com", companyA.getId()).plainKey();
            apiKeyB = apiClientService.create("client-b", "b@example.com", companyB.getId()).plainKey();
            apiKeyValidation = apiClientService.create("client-val", "v@example.com", companyVal.getId()).plainKey();
            seeded = true;
        }
    }

    @Test
    @DisplayName("POST /notifications/bulk rechaza lotes por encima de MAX_BATCH_SIZE con 400")
    void bulkExceedingMaxBatchSizeReturnsBadRequest() throws Exception {
        String items = IntStream.range(0, BulkNotificationRequestDto.MAX_BATCH_SIZE + 1)
                .mapToObj(i -> """
                        {"channel":"EMAIL","to":"u%d@example.com","message":"hola"}""".formatted(i))
                .collect(Collectors.joining(","));

        mockMvc.perform(post("/api/v1/notifications/bulk")
                        .header(ApiKeyAuthFilter.HEADER, apiKeyValidation)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notifications\":[" + items + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.notifications").isNotEmpty());
    }

    @Test
    @DisplayName("POST /notifications rechaza metadata con más de 50 entradas con 400")
    void metadataExceedingMaxEntriesReturnsBadRequest() throws Exception {
        String entries = IntStream.range(0, 51)
                .mapToObj(i -> "\"k" + i + "\":\"v" + i + "\"")
                .collect(Collectors.joining(","));

        mockMvc.perform(post("/api/v1/notifications")
                        .header(ApiKeyAuthFilter.HEADER, apiKeyValidation)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channel\":\"EMAIL\",\"to\":\"u@example.com\",\"message\":\"hola\","
                                + "\"metadata\":{" + entries + "}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.metadata").isNotEmpty());
    }

    @Test
    @DisplayName("POST /admin/auth/login aplica rate limit por IP y devuelve 429 con Retry-After")
    void loginExceedingRateLimitReturnsTooManyRequests() throws Exception {
        String body = """
                {"email":"super@ratelimit.local","password":"wrong-password"}""";

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/v1/admin/auth/login")
                            .header("X-Forwarded-For", "198.51.100.10")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isUnauthorized());
        }

        // 3er intento desde la misma IP -> 429 Too Many Requests
        mockMvc.perform(post("/api/v1/admin/auth/login")
                        .header("X-Forwarded-For", "198.51.100.10")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(header().string(RateLimitFilter.RATE_LIMIT_REMAINING_HEADER, "0"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("Too Many Requests"));

        // Otra IP mantiene su propio cupo
        mockMvc.perform(post("/api/v1/admin/auth/login")
                        .header("X-Forwarded-For", "198.51.100.11")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("GET /notifications/channels aplica rate limit por empresa y aísla entre empresas")
    void apiKeyExceedingRateLimitReturnsTooManyRequestsAndIsolatesCompanies() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/api/v1/notifications/channels")
                            .header(ApiKeyAuthFilter.HEADER, apiKeyA))
                    .andExpect(status().isOk())
                    .andExpect(header().exists(RateLimitFilter.RATE_LIMIT_REMAINING_HEADER));
        }

        // 4ta petición de empresa A -> 429 Too Many Requests
        mockMvc.perform(get("/api/v1/notifications/channels")
                        .header(ApiKeyAuthFilter.HEADER, apiKeyA))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(header().string(RateLimitFilter.RATE_LIMIT_REMAINING_HEADER, "0"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("Too Many Requests"));

        // Empresa B no se ve afectada por el límite de empresa A
        mockMvc.perform(get("/api/v1/notifications/channels")
                        .header(ApiKeyAuthFilter.HEADER, apiKeyB))
                .andExpect(status().isOk());
    }

    private Company createCompany(String code, String name) {
        Company company = new Company();
        company.setCode(code);
        company.setName(name);
        company.setActive(true);
        return companyRepository.save(company);
    }
}
