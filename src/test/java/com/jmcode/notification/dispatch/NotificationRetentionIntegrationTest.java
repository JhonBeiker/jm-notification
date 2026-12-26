package com.jmcode.notification.dispatch;

import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.dispatch.entity.NotificationLog;
import com.jmcode.notification.dispatch.repository.NotificationLogRepository;
import com.jmcode.notification.dispatch.service.NotificationRetentionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@TestPropertySource(properties = {
        "notification.email.enabled=false",
        "notification.telegram.enabled=false",
        "notification.whatsapp.enabled=false",
        "notification.queue.worker-enabled=false",
        "notification.retention.enabled=false",
        "notification.retention.payload-days=7",
        "notification.retention.log-days=30",
        "notification.retention.batch-size=2",
        "notification.retention.max-batches-per-run=10",
        "notification.auth.admin-email=admin@jmcode.local",
        "notification.auth.admin-password=TestPassword!2026",
        "notification.auth.jwt-secret=retention-test-secret-of-32-chars",
        "notification.email.password-encryption-key=dGVzdC1rZXktMzItYnl0ZXMtZm9yLWFlcy1nY20hISE=",
        "spring.datasource.url=jdbc:h2:mem:jm-notification-retention;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class NotificationRetentionIntegrationTest {

    @Autowired
    private NotificationLogRepository repository;

    @Autowired
    private NotificationRetentionService retentionService;

    @BeforeEach
    void clean() {
        repository.deleteAll();
    }

    @Test
    @DisplayName("limpia payload_json de FAILED expirados y purga en lotes logs terminales antiguos sin tocar QUEUED/PROCESSING")
    void purgesExpiredPayloadsAndTerminalLogsInBatches() {
        Instant now = Instant.now();

        // FAILED expirado de payload (10 días) pero dentro de retención de log (30 días)
        NotificationLog failedOldPayload = saveLog(NotificationStatus.FAILED, now.minus(10, ChronoUnit.DAYS), "{\"big\":true}");
        // FAILED reciente (2 días): conserva payload y registro
        NotificationLog failedRecent = saveLog(NotificationStatus.FAILED, now.minus(2, ChronoUnit.DAYS), "{\"keep\":true}");
        // 3 terminales antiguos (>30 días) para ejercitar batch-size=2 (requiere 2 lotes)
        NotificationLog oldSent1 = saveLog(NotificationStatus.SENT, now.minus(45, ChronoUnit.DAYS), null);
        NotificationLog oldSent2 = saveLog(NotificationStatus.SENT, now.minus(40, ChronoUnit.DAYS), null);
        NotificationLog oldSkipped = saveLog(NotificationStatus.SKIPPED, now.minus(35, ChronoUnit.DAYS), null);
        // QUEUED antiguo (>30 días): nunca se purga
        NotificationLog oldQueued = saveLog(NotificationStatus.QUEUED, now.minus(60, ChronoUnit.DAYS), "{\"queued\":true}");
        // PROCESSING antiguo (>30 días): nunca se purga
        NotificationLog oldProcessing = saveLog(NotificationStatus.PROCESSING, now.minus(60, ChronoUnit.DAYS), "{\"proc\":true}");

        NotificationRetentionService.RetentionRunResult result = retentionService.purgeExpired();

        assertEquals(1, result.payloadsCleared());
        assertEquals(3, result.logsDeleted());

        // failedOldPayload sigue existiendo pero con payloadJson=null
        NotificationLog reloadedFailedOld = repository.findById(failedOldPayload.getId()).orElseThrow();
        assertNull(reloadedFailedOld.getPayloadJson());

        // failedRecent conserva payloadJson
        NotificationLog reloadedFailedRecent = repository.findById(failedRecent.getId()).orElseThrow();
        assertNotNull(reloadedFailedRecent.getPayloadJson());

        // Terminales antiguos eliminados
        assertFalse(repository.existsById(oldSent1.getId()));
        assertFalse(repository.existsById(oldSent2.getId()));
        assertFalse(repository.existsById(oldSkipped.getId()));

        // QUEUED y PROCESSING preservados con su payload
        assertTrue(repository.existsById(oldQueued.getId()));
        assertNotNull(repository.findById(oldQueued.getId()).orElseThrow().getPayloadJson());
        assertTrue(repository.existsById(oldProcessing.getId()));
        assertNotNull(repository.findById(oldProcessing.getId()).orElseThrow().getPayloadJson());
    }

    private NotificationLog saveLog(NotificationStatus status, Instant createdAt, String payloadJson) {
        NotificationLog entry = new NotificationLog();
        entry.setChannel(ChannelType.EMAIL);
        entry.setStatus(status);
        entry.setRecipient("user@example.com");
        entry.setDetail("test");
        entry.setPayloadJson(payloadJson);
        entry.setCreatedAt(createdAt);
        return repository.saveAndFlush(entry);
    }
}
