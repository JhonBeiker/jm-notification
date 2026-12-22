package com.jmcode.notification.migration.client;

import com.jmcode.notification.common.exception.ConflictException;
import com.jmcode.notification.common.exception.UpstreamServiceException;
import com.jmcode.notification.config.NotificationProperties;
import com.jmcode.notification.migration.controller.SyncInboundController;
import com.jmcode.notification.migration.dto.ConflictStrategy;
import com.jmcode.notification.migration.dto.EmailTemplateExportItem;
import com.jmcode.notification.migration.dto.MigrationExportBundle;
import com.jmcode.notification.migration.dto.MigrationImportReport;
import com.jmcode.notification.migration.dto.MigrationScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RemoteSyncClientTest {

    private static final String TARGET = "https://prod.example.local";
    private static final String TOKEN = "sync-secret-token";

    private MockRestServiceServer server;
    private RemoteSyncClient client;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RemoteSyncClient(builder, props(true, TARGET + "/", TOKEN), objectMapper);
    }

    @Test
    void pushesBundleWithSyncTokenAndQueryParams() {
        server.expect(requestTo(TARGET + "/api/v1/sync/import?conflictStrategy=UPSERT&dryRun=false&include=EMAIL_TEMPLATES"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(SyncInboundController.SYNC_TOKEN_HEADER, TOKEN))
                .andRespond(withSuccess("""
                        {
                          "dryRun": false,
                          "conflictStrategy": "UPSERT",
                          "companies": {"created": 0, "updated": 0, "skipped": 0},
                          "emailAccounts": {"created": 0, "updated": 0, "skipped": 0},
                          "emailTemplates": {"created": 1, "updated": 0, "skipped": 0},
                          "telegramBots": {"created": 0, "updated": 0, "skipped": 0},
                          "warnings": []
                        }
                        """, MediaType.APPLICATION_JSON));

        MigrationImportReport report = client.push(
                sampleBundle(), Set.of(MigrationScope.EMAIL_TEMPLATES), ConflictStrategy.UPSERT, false);

        assertEquals(1, report.emailTemplates().created());
        server.verify();
    }

    @Test
    void translatesRemote400IntoIllegalArgumentException() {
        server.expect(requestTo(TARGET + "/api/v1/sync/import?conflictStrategy=UPSERT&dryRun=false&include=EMAIL_TEMPLATES"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"Company not found for code: acme\"}"));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                client.push(sampleBundle(), Set.of(MigrationScope.EMAIL_TEMPLATES), ConflictStrategy.UPSERT, false));

        assertTrue(ex.getMessage().contains("Company not found for code: acme"));
    }

    @Test
    void translatesRemote409IntoConflictException() {
        server.expect(requestTo(TARGET + "/api/v1/sync/import?conflictStrategy=FAIL&dryRun=false&include=EMAIL_TEMPLATES"))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"Email template already exists: bienvenida\"}"));

        ConflictException ex = assertThrows(ConflictException.class, () ->
                client.push(sampleBundle(), Set.of(MigrationScope.EMAIL_TEMPLATES), ConflictStrategy.FAIL, false));

        assertTrue(ex.getMessage().contains("Email template already exists: bienvenida"));
    }

    @Test
    void translatesRemote401And500IntoUpstreamServiceException() {
        server.expect(requestTo(TARGET + "/api/v1/sync/import?conflictStrategy=UPSERT&dryRun=true&include=EMAIL_TEMPLATES"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"message\":\"Invalid sync token\"}"));

        UpstreamServiceException ex = assertThrows(UpstreamServiceException.class, () ->
                client.push(sampleBundle(), Set.of(MigrationScope.EMAIL_TEMPLATES), ConflictStrategy.UPSERT, true));

        assertEquals(401, ex.getStatus());
        assertEquals("sync-target", ex.getProvider());
    }

    @Test
    void rejectsPushWhenSyncIsDisabledOrIncomplete() {
        RemoteSyncClient disabled = new RemoteSyncClient(
                RestClient.builder(), props(false, TARGET, TOKEN), objectMapper);
        assertThrows(IllegalStateException.class, () ->
                disabled.push(sampleBundle(), Set.of(MigrationScope.EMAIL_TEMPLATES), ConflictStrategy.UPSERT, false));

        RemoteSyncClient missingToken = new RemoteSyncClient(
                RestClient.builder(), props(true, TARGET, ""), objectMapper);
        assertThrows(IllegalStateException.class, () ->
                missingToken.push(sampleBundle(), Set.of(MigrationScope.EMAIL_TEMPLATES), ConflictStrategy.UPSERT, false));
    }

    private static NotificationProperties props(boolean enabled, String targetUrl, String targetToken) {
        return new NotificationProperties(
                null, null, null, null,
                new NotificationProperties.Sync(enabled, targetUrl, targetToken, ""),
                null);
    }

    private static MigrationExportBundle sampleBundle() {
        return new MigrationExportBundle(
                MigrationExportBundle.CURRENT_SCHEMA_VERSION,
                Instant.now(),
                false,
                null,
                null,
                List.of(new EmailTemplateExportItem(
                        "acme", "bienvenida", "Hola", "<p>Hola</p>", "html", null, true)),
                null
        );
    }
}
