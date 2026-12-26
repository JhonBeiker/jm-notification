package com.jmcode.notification.dispatch;

import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.company.service.CompanyService;
import com.jmcode.notification.dispatch.service.NotificationQueueService;
import com.jmcode.notification.dispatch.service.WebhookSigner;
import com.jmcode.notification.security.entity.AdminUser;
import com.jmcode.notification.security.filter.ApiKeyAuthFilter;
import com.jmcode.notification.security.model.Role;
import com.jmcode.notification.security.repository.AdminUserRepository;
import com.jmcode.notification.security.service.ApiClientService;
import com.jmcode.notification.security.service.JwtService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "notification.email.enabled=false",
        "notification.telegram.enabled=false",
        "notification.whatsapp.enabled=false",
        "notification.queue.worker-enabled=false",
        "notification.webhook.enabled=true",
        "notification.webhook.allow-private-addresses=true",
        "notification.webhook.max-attempts=2",
        "notification.webhook.retry-delay=50ms",
        "notification.auth.admin-email=wh-admin@jmcode.local",
        "notification.auth.admin-password=TestPassword!2026",
        "notification.auth.jwt-secret=webhook-integration-secret-32-chr",
        "notification.email.password-encryption-key=dGVzdC1rZXktMzItYnl0ZXMtZm9yLWFlcy1nY20hISE=",
        "spring.datasource.url=jdbc:h2:mem:jm-notification-webhook;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class DeliveryWebhookIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CompanyService companyService;

    @Autowired
    private ApiClientService apiClientService;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private NotificationQueueService queueService;

    @Autowired
    private ObjectMapper objectMapper;

    private HttpServer receiverServer;

    @AfterEach
    void tearDown() {
        if (receiverServer != null) {
            receiverServer.stop(0);
        }
    }

    @Test
    @DisplayName("dispara callback firmado con HMAC-SHA256 al completarse una notificación encolada")
    void dispatchesSignedWebhookWhenQueuedNotificationReachesTerminalState() throws Exception {
        String secret = "whsec_integration_test_secret";
        CountDownLatch receivedLatch = new CountDownLatch(1);
        AtomicReference<String> receivedBody = new AtomicReference<>();
        AtomicReference<String> receivedSignature = new AtomicReference<>();
        AtomicReference<String> receivedTimestamp = new AtomicReference<>();
        AtomicReference<String> receivedEvent = new AtomicReference<>();
        AtomicReference<String> receivedNotificationId = new AtomicReference<>();

        receiverServer = startReceiverServer(receivedLatch, receivedBody, receivedSignature,
                receivedTimestamp, receivedEvent, receivedNotificationId);
        String callbackUrl = "http://127.0.0.1:" + receiverServer.getAddress().getPort() + "/hook";

        Company company = new Company();
        company.setCode("wh-co");
        company.setName("Webhook Co");
        company.setActive(true);
        company = companyService.save(company);

        var createdClient = apiClientService.create("wh-client", "dev@wh.local", company.getId());
        AdminUser superAdmin = adminUserRepository.findByEmailIgnoreCase("wh-admin@jmcode.local").orElseThrow();
        String adminJwt = jwtService.issue(superAdmin.getId(), superAdmin.getEmail(), Role.SUPER_ADMIN, null);

        // Configurar webhook y secreto en el ApiClient
        mockMvc.perform(put("/api/v1/admin/api-clients/" + createdClient.client().getId() + "/webhook")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"webhookUrl":"%s","webhookSecret":"%s"}
                                """.formatted(callbackUrl, secret)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.webhookUrl").value(callbackUrl))
                .andExpect(jsonPath("$.hasWebhookSecret").value(true));

        // Encolar envío asíncrono con API Key
        MvcResult enqueueResult = mockMvc.perform(post("/api/v1/notifications?async=true")
                        .header(ApiKeyAuthFilter.HEADER, createdClient.plainKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"channel":"EMAIL","to":"dest@example.com","subject":"Hola","message":"Probando webhook"}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn();

        Long notificationId = objectMapper.readTree(enqueueResult.getResponse().getContentAsString())
                .get("id").asLong();

        // Drenar la cola (el canal EMAIL está disabled -> pasa a estado terminal SKIPPED y dispara webhook)
        int processed = queueService.processPendingBatch();
        assertEquals(1, processed);

        assertTrue(receivedLatch.await(5, TimeUnit.SECONDS), "Expected delivery webhook to be called");
        assertNotNull(receivedBody.get());
        assertEquals("notification.completed", receivedEvent.get());
        assertEquals(String.valueOf(notificationId), receivedNotificationId.get());

        long ts = Long.parseLong(receivedTimestamp.get());
        String expectedSignature = WebhookSigner.sign(secret, ts, receivedBody.get());
        assertEquals(expectedSignature, receivedSignature.get());

        JsonNode json = objectMapper.readTree(receivedBody.get());
        assertEquals(notificationId, json.get("notificationId").asLong());
        assertEquals("SKIPPED", json.get("status").asString());
        assertEquals("EMAIL", json.get("channel").asString());
    }

    private static HttpServer startReceiverServer(
            CountDownLatch latch,
            AtomicReference<String> bodyRef,
            AtomicReference<String> sigRef,
            AtomicReference<String> tsRef,
            AtomicReference<String> eventRef,
            AtomicReference<String> idRef
    ) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            byte[] bytes = exchange.getRequestBody().readAllBytes();
            bodyRef.set(new String(bytes, StandardCharsets.UTF_8));
            sigRef.set(exchange.getRequestHeaders().getFirst(WebhookSigner.SIGNATURE_HEADER));
            tsRef.set(exchange.getRequestHeaders().getFirst(WebhookSigner.TIMESTAMP_HEADER));
            eventRef.set(exchange.getRequestHeaders().getFirst(WebhookSigner.EVENT_HEADER));
            idRef.set(exchange.getRequestHeaders().getFirst(WebhookSigner.NOTIFICATION_ID_HEADER));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
            latch.countDown();
        });
        server.start();
        return server;
    }
}
