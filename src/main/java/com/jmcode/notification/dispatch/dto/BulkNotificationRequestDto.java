package com.jmcode.notification.dispatch.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record BulkNotificationRequestDto(
        @NotEmpty
        @Size(max = MAX_BATCH_SIZE, message = "bulk request must not exceed " + MAX_BATCH_SIZE + " notifications")
        List<@Valid NotificationRequestDto> notifications
) {
    public static final int MAX_BATCH_SIZE = 100;
}
