package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.channel.NotificationChannel;
import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationRequest;
import com.jmcode.notification.channel.NotificationResult;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.dispatch.dto.NotificationRequestDto;
import com.jmcode.notification.dispatch.entity.NotificationLog;
import com.jmcode.notification.common.exception.ConflictException;
import com.jmcode.notification.common.exception.NotificationSendException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationServiceTest {

    private NotificationService service;
    private NotificationLogService logService;
    private AtomicInteger channelCalls;

    @BeforeEach
    void setUp() {
        channelCalls = new AtomicInteger();
        NotificationChannel email = new NotificationChannel() {
            @Override
            public ChannelType supports() {
                return ChannelType.EMAIL;
            }

            @Override
            public boolean isEnabled() {
                return true;
            }

            @Override
            public NotificationResult send(NotificationRequest request) {
                channelCalls.incrementAndGet();
                if ("fail@example.com".equals(request.to())) {
                    return NotificationResult.failed(ChannelType.EMAIL, request.to(), "smtp error");
                }
                return NotificationResult.sent(ChannelType.EMAIL, request.to(), "msg-1");
            }
        };
        logService = mock(NotificationLogService.class);
        service = new NotificationService(List.of(email), logService);
    }

    @Test
    void sendSuccess() {
        NotificationResult result = service.send(new NotificationRequestDto(
                ChannelType.EMAIL, "ok@example.com", "Hi", "Body", null, Map.of(), null, Map.of(), List.of()
        ));
        assertEquals(NotificationStatus.SENT, result.status());
        assertEquals("msg-1", result.providerMessageId());
        verify(logService).record(any(NotificationRequest.class), any(NotificationResult.class));
    }

    @Test
    void sendFailureThrows() {
        NotificationRequestDto dto = new NotificationRequestDto(
                ChannelType.EMAIL, "fail@example.com", "Hi", "Body", null, Map.of(), null, Map.of(), List.of()
        );
        assertThrows(NotificationSendException.class, () -> service.send(dto));
        verify(logService).record(any(NotificationRequest.class), any(NotificationResult.class));
    }

    @Test
    void channelStatus() {
        Map<ChannelType, Boolean> status = service.channelStatus();
        assertTrue(status.get(ChannelType.EMAIL));
    }

    @Test
    void sendWithIdempotencyKeyReplaysWithoutCallingChannelTwice() {
        NotificationLog existing = new NotificationLog();
        existing.setId(50L);
        existing.setChannel(ChannelType.EMAIL);
        existing.setStatus(NotificationStatus.SENT);
        existing.setRecipient("ok@example.com");
        existing.setProviderMessageId("msg-cached");
        existing.setCreatedAt(Instant.now());

        when(logService.reserveIdempotencyKey(any(), eq("idem-1")))
                .thenReturn(new NotificationLogService.IdempotencyReservation(existing, false));

        NotificationResult result = service.send(new NotificationRequestDto(
                ChannelType.EMAIL, "ok@example.com", "Hi", "Body", null, Map.of(), null, Map.of(), List.of()
        ), "idem-1");

        assertEquals(NotificationStatus.SENT, result.status());
        assertEquals("msg-cached", result.providerMessageId());
        assertEquals(0, channelCalls.get());
    }

    @Test
    void sendWithInFlightIdempotencyKeyThrowsConflict() {
        NotificationLog inFlight = new NotificationLog();
        inFlight.setId(51L);
        inFlight.setChannel(ChannelType.EMAIL);
        inFlight.setStatus(NotificationStatus.PROCESSING);
        inFlight.setRecipient("ok@example.com");

        when(logService.reserveIdempotencyKey(any(), eq("idem-busy")))
                .thenReturn(new NotificationLogService.IdempotencyReservation(inFlight, false));

        NotificationRequestDto dto = new NotificationRequestDto(
                ChannelType.EMAIL, "ok@example.com", "Hi", "Body", null, Map.of(), null, Map.of(), List.of()
        );
        assertThrows(ConflictException.class, () -> service.send(dto, "idem-busy"));
        assertEquals(0, channelCalls.get());
    }
}
