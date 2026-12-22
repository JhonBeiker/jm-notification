package com.jmcode.notification.migration.controller;

import com.jmcode.notification.common.exception.InvalidCredentialsException;
import com.jmcode.notification.config.NotificationProperties;
import com.jmcode.notification.migration.dto.ConflictStrategy;
import com.jmcode.notification.migration.dto.MigrationExportBundle;
import com.jmcode.notification.migration.service.MigrationService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class SyncInboundControllerTest {

    @Test
    void rejectsWithIllegalStateWhenInboundTokenNotConfigured() {
        MigrationService migrationService = mock(MigrationService.class);
        NotificationProperties props = new NotificationProperties(
                null, null, null, null,
                new NotificationProperties.Sync(false, "", "", ""),
                null);
        SyncInboundController controller = new SyncInboundController(props, migrationService);

        MigrationExportBundle bundle = new MigrationExportBundle(
                1, Instant.now(), false, null, null, List.of(), null);

        assertThrows(IllegalStateException.class, () ->
                controller.receiveSync("any-token", bundle, null, ConflictStrategy.UPSERT, false));
        verifyNoInteractions(migrationService);
    }

    @Test
    void rejectsWithInvalidCredentialsWhenTokenDoesNotMatch() {
        MigrationService migrationService = mock(MigrationService.class);
        NotificationProperties props = new NotificationProperties(
                null, null, null, null,
                new NotificationProperties.Sync(false, "", "", "expected-token"),
                null);
        SyncInboundController controller = new SyncInboundController(props, migrationService);

        MigrationExportBundle bundle = new MigrationExportBundle(
                1, Instant.now(), false, null, null, List.of(), null);

        assertThrows(InvalidCredentialsException.class, () ->
                controller.receiveSync("wrong-token", bundle, null, ConflictStrategy.UPSERT, false));
        assertThrows(InvalidCredentialsException.class, () ->
                controller.receiveSync(null, bundle, null, ConflictStrategy.UPSERT, false));
        verifyNoInteractions(migrationService);
    }
}
