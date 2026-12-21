package com.jmcode.notification.migration;

import com.jayway.jsonpath.JsonPath;
import com.jmcode.notification.common.exception.UpstreamServiceException;
import com.jmcode.notification.email.entity.EmailTemplate;
import com.jmcode.notification.email.repository.EmailTemplateRepository;
import com.jmcode.notification.migration.client.RemoteSyncClient;
import com.jmcode.notification.migration.controller.SyncInboundController;
import com.jmcode.notification.migration.dto.ConflictStrategy;
import com.jmcode.notification.migration.dto.MigrationImportReport;
import com.jmcode.notification.migration.dto.MigrationImportReport.SectionResult;
import com.jmcode.notification.migration.dto.MigrationScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "notification.email.enabled=true",
        "notification.auth.admin-email=super-sync@jmcode.local",
        "notification.auth.admin-password=TestPassword!2026",
        "notification.auth.jwt-secret=sync-integration-test-secret-32chars",
        "notification.email.password-encryption-key=dGVzdC1rZXktMzItYnl0ZXMtZm9yLWFlcy1nY20hISE=",
        "notification.sync.enabled=true",
        "notification.sync.target-url=https://prod.example.local/",
        "notification.sync.target-token=stage-to-prod-secret",
        "notification.sync.inbound-token=prod-inbound-secret",
        "spring.datasource.url=jdbc:h2:mem:jm-notification-sync;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class SyncIntegrationTest {

    private static final String INBOUND_TOKEN = "prod-inbound-secret";
    private static final String ADMIN_A_EMAIL = "admin-sync-a@empresa.local";
    private static final String ADMIN_A_PASSWORD = "AdminSyncA!2026";

    private static boolean seeded;
    private static long companyAId;
    private static long companyBId;
    private static long templateAId;
    private static long templateBId;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EmailTemplateRepository emailTemplateRepository;

    @MockitoBean
    private RemoteSyncClient remoteSyncClient;

    private String superToken;
    private String adminAToken;

    @BeforeEach
    void setUp() throws Exception {
        reset(remoteSyncClient);
        superToken = login("super-sync@jmcode.local", "TestPassword!2026");
        if (!seeded) {
            companyAId = createCompany("sync-a", "Sync Company A");
            companyBId = createCompany("sync-b", "Sync Company B");
            createAdmin(ADMIN_A_EMAIL, ADMIN_A_PASSWORD, companyAId);
            templateAId = createEmailTemplate(superToken, companyAId, "bienvenida", "Hola {{nombre}}", "<h1>Hola</h1>");
            templateBId = createEmailTemplate(superToken, companyBId, "factura", "Factura {{id}}", "<p>Factura</p>");
            seeded = true;
        }
        adminAToken = login(ADMIN_A_EMAIL, ADMIN_A_PASSWORD);
    }

    @Test
    @DisplayName("GET /sync-status devuelve estado y targetUrl normalizado sin exponer tokens")
    void syncStatusReturnsPublicConfig() throws Exception {
        mockMvc.perform(get("/api/v1/admin/migration/sync-status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.targetUrl").value("https://prod.example.local"));
    }

    @Test
    @DisplayName("inbound /api/v1/sync/import valida X-Sync-Token, soporta dryRun e importa plantillas")
    void inboundSyncAuthDryRunAndImport() throws Exception {
        String bundle = """
                {
                  "schemaVersion": 1,
                  "emailTemplates": [
                    {
                      "companyCode": "sync-a",
                      "name": "promo-prod",
                      "subject": "Promo",
                      "content": "<p>Oferta</p>",
                      "contentType": "html",
                      "active": true
                    }
                  ]
                }
                """;

        // Sin token -> 401
        mockMvc.perform(post("/api/v1/sync/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bundle))
                .andExpect(status().isUnauthorized());

        // Token incorrecto -> 401
        mockMvc.perform(post("/api/v1/sync/import")
                        .header(SyncInboundController.SYNC_TOKEN_HEADER, "wrong")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bundle))
                .andExpect(status().isUnauthorized());

        // dryRun=true -> 200 pero NO persiste
        mockMvc.perform(post("/api/v1/sync/import")
                        .header(SyncInboundController.SYNC_TOKEN_HEADER, INBOUND_TOKEN)
                        .param("dryRun", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bundle))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.emailTemplates.created").value(1));

        assertThat(emailTemplateRepository.existsByCompanyIdAndNameIgnoreCase(companyAId, "promo-prod")).isFalse();

        // Import real -> 200 y persiste
        mockMvc.perform(post("/api/v1/sync/import")
                        .header(SyncInboundController.SYNC_TOKEN_HEADER, INBOUND_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bundle))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.emailTemplates.created").value(1));

        assertThat(emailTemplateRepository.existsByCompanyIdAndNameIgnoreCase(companyAId, "promo-prod")).isTrue();

        // Empresa inexistente en destino -> 400
        String unknownCompanyBundle = bundle.replace("sync-a", "no-existe");
        mockMvc.perform(post("/api/v1/sync/import")
                        .header(SyncInboundController.SYNC_TOKEN_HEADER, INBOUND_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(unknownCompanyBundle))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("push individual actualiza lastSyncedAt sin alterar updatedAt y respeta dryRun")
    void pushSingleTemplateUpdatesLastSyncedAtWithoutTouchingUpdatedAt() throws Exception {
        EmailTemplate before = emailTemplateRepository.findById(templateAId).orElseThrow();
        Instant originalUpdatedAt = before.getUpdatedAt();

        when(remoteSyncClient.push(any(), eq(Set.of(MigrationScope.EMAIL_TEMPLATES)), eq(ConflictStrategy.UPSERT), eq(true)))
                .thenReturn(templateReport(true, ConflictStrategy.UPSERT, 1, 0, 0));

        // dryRun=true no toca lastSyncedAt
        mockMvc.perform(post("/api/v1/admin/email-templates/{id}/sync", templateAId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .param("dryRun", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetUrl").value("https://prod.example.local"))
                .andExpect(jsonPath("$.report.dryRun").value(true))
                .andExpect(jsonPath("$.report.emailTemplates.created").value(1));

        EmailTemplate afterDryRun = emailTemplateRepository.findById(templateAId).orElseThrow();
        assertThat(afterDryRun.getLastSyncedAt()).isEqualTo(before.getLastSyncedAt());

        // Push real actualiza lastSyncedAt y mantiene updatedAt intacto
        when(remoteSyncClient.push(any(), eq(Set.of(MigrationScope.EMAIL_TEMPLATES)), eq(ConflictStrategy.UPSERT), eq(false)))
                .thenReturn(templateReport(false, ConflictStrategy.UPSERT, 0, 1, 0));

        mockMvc.perform(post("/api/v1/admin/email-templates/{id}/sync", templateAId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncedAt", notNullValue()))
                .andExpect(jsonPath("$.report.emailTemplates.updated").value(1));

        EmailTemplate afterSync = emailTemplateRepository.findById(templateAId).orElseThrow();
        assertThat(afterSync.getLastSyncedAt()).isNotNull();
        assertThat(afterSync.getUpdatedAt()).isEqualTo(originalUpdatedAt);

        // GET devuelve lastSyncedAt
        mockMvc.perform(get("/api/v1/admin/email-templates/{id}", templateAId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastSyncedAt", notNullValue()));
    }

    @Test
    @DisplayName("ADMIN no puede sincronizar plantilla de otra empresa ni empujar COMPANIES")
    void adminScopeEnforcedOnSingleAndBatchPush() throws Exception {
        // Plantilla de empresa B -> 403
        mockMvc.perform(post("/api/v1/admin/email-templates/{id}/sync", templateBId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken))
                .andExpect(status().isForbidden());

        // Batch push COMPANIES -> 403
        mockMvc.perform(post("/api/v1/admin/migration/push")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .param("include", "COMPANIES"))
                .andExpect(status().isForbidden());

        // Batch push otra empresa -> 403
        mockMvc.perform(post("/api/v1/admin/migration/push")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .param("companyId", String.valueOf(companyBId)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("push en lote sincroniza EMAIL_TEMPLATES por defecto y propaga fallo upstream como 502")
    void batchPushAndUpstreamFailure() throws Exception {
        when(remoteSyncClient.push(any(), eq(Set.of(MigrationScope.EMAIL_TEMPLATES)), eq(ConflictStrategy.UPSERT), eq(false)))
                .thenReturn(templateReport(false, ConflictStrategy.UPSERT, 1, 0, 0));

        mockMvc.perform(post("/api/v1/admin/migration/push")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .param("companyId", String.valueOf(companyBId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetUrl").value("https://prod.example.local"))
                .andExpect(jsonPath("$.report.emailTemplates.created").value(1));

        EmailTemplate syncedB = emailTemplateRepository.findById(templateBId).orElseThrow();
        assertThat(syncedB.getLastSyncedAt()).isNotNull();

        // Fallo upstream -> 502 Bad Gateway
        when(remoteSyncClient.push(any(), any(), any(), anyBoolean()))
                .thenThrow(new UpstreamServiceException("sync-target", 500, "Remote error", null));

        mockMvc.perform(post("/api/v1/admin/email-templates/{id}/sync", templateAId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken))
                .andExpect(status().isBadGateway());
    }

    private static MigrationImportReport templateReport(
            boolean dryRun, ConflictStrategy strategy, int created, int updated, int skipped) {
        return new MigrationImportReport(
                dryRun,
                strategy,
                SectionResult.empty(),
                SectionResult.empty(),
                new SectionResult(created, updated, skipped),
                SectionResult.empty(),
                List.of()
        );
    }

    private String login(String email, String password) throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private long createCompany(String code, String name) throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/companies")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"name\":\"" + name + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private void createAdmin(String email, String password, long companyId) throws Exception {
        mockMvc.perform(post("/api/v1/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","name":"Admin","password":"%s","role":"ADMIN","companyId":%d,"active":true}
                                """.formatted(email, password, companyId)))
                .andExpect(status().isCreated());
    }

    private long createEmailTemplate(String token, long companyId, String name, String subject, String content)
            throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/email-templates")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "companyId": %d,
                                  "name": "%s",
                                  "subject": "%s",
                                  "content": "%s",
                                  "contentType": "html",
                                  "active": true
                                }
                                """.formatted(companyId, name, subject, content)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }
}
