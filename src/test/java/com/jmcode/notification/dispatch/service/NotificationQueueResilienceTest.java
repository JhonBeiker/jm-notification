package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationChannel;
import com.jmcode.notification.channel.NotificationRequest;
import com.jmcode.notification.channel.NotificationResult;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.company.service.CompanyScope;
import com.jmcode.notification.config.NotificationProperties;
import com.jmcode.notification.dispatch.config.CircuitBreakerProperties;
import com.jmcode.notification.dispatch.entity.NotificationLog;
import com.jmcode.notification.dispatch.repository.NotificationLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationQueueResilienceTest {

    private NotificationLogRepository repository;
    private CompanyScope companyScope;
    private ObjectMapper objectMapper;
    private TransactionTemplate txTemplate;
    private NotificationProperties properties;

    @BeforeEach
    void setUp() {
        repository = mock(NotificationLogRepository.class);
        companyScope = mock(CompanyScope.class);
        objectMapper = new ObjectMapper();
        txTemplate = mock(TransactionTemplate.class);
        when(txTemplate.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(mock(TransactionStatus.class));
        });
        doAnswer(inv -> {
            Consumer<TransactionStatus> cb = inv.getArgument(0);
            cb.accept(mock(TransactionStatus.class));
            return null;
        }).when(txTemplate).executeWithoutResult(any());

        NotificationProperties.Queue queue = new NotificationProperties.Queue(
                true, Duration.ofSeconds(5), 20, 1, 3,
                Duration.ofSeconds(30), Duration.ofMinutes(2), Duration.ofMinutes(5)
        );
        properties = new NotificationProperties(null, null, null, queue, null, null);
    }

    @Test
    void permanentFailureSkipsRetriesImmediately() {
        AtomicInteger calls = new AtomicInteger();
        NotificationChannel channel = channelStub(req -> {
            calls.incrementAndGet();
            return NotificationResult.permanentFailure(ChannelType.EMAIL, req.to(), "Template not found");
        });
        ProviderCircuitBreaker breaker = new ProviderCircuitBreaker(
                new CircuitBreakerProperties(true, 2, Duration.ofSeconds(30), 1));
        NotificationQueueService service = new NotificationQueueService(
                List.of(channel), repository, companyScope, properties, objectMapper, txTemplate, breaker);

        NotificationLog entry = processingEntry(1L, 3);
        when(repository.findById(1L)).thenReturn(Optional.of(entry));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.deliver(1L);

        assertEquals(1, calls.get());
        assertEquals(1, entry.getAttempts());
        assertEquals(NotificationStatus.FAILED, entry.getStatus());
        assertNull(entry.getNextAttemptAt());
        assertEquals(ProviderCircuitBreaker.State.CLOSED, breaker.getState("EMAIL:acme"));
    }

    @Test
    void openCircuitBreakerFailsFastAndRequeuesWithBackoff() {
        AtomicInteger calls = new AtomicInteger();
        NotificationChannel channel = channelStub(req -> {
            calls.incrementAndGet();
            return NotificationResult.failed(ChannelType.EMAIL, req.to(), "SMTP 503");
        });
        ProviderCircuitBreaker breaker = new ProviderCircuitBreaker(
                new CircuitBreakerProperties(true, 2, Duration.ofSeconds(60), 1));
        NotificationQueueService service = new NotificationQueueService(
                List.of(channel), repository, companyScope, properties, objectMapper, txTemplate, breaker);

        // Two failures open the circuit
        NotificationLog e1 = processingEntry(10L, 3);
        when(repository.findById(10L)).thenReturn(Optional.of(e1));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        service.deliver(10L);
        e1.setStatus(NotificationStatus.PROCESSING);
        service.deliver(10L);
        assertEquals(2, calls.get());
        assertEquals(ProviderCircuitBreaker.State.OPEN, breaker.getState("EMAIL:acme"));

        // Third notification hits OPEN circuit: does not invoke channel, stays QUEUED for retry
        NotificationLog e2 = processingEntry(11L, 3);
        when(repository.findById(11L)).thenReturn(Optional.of(e2));
        service.deliver(11L);

        assertEquals(2, calls.get());
        assertEquals(NotificationStatus.QUEUED, e2.getStatus());
        assertNotNull(e2.getNextAttemptAt());
    }

    private NotificationLog processingEntry(Long id, int maxAttempts) {
        NotificationRequest req = new NotificationRequest(
                ChannelType.EMAIL, "u@example.com", "sub", "body", "acme", Map.of(), null, Map.of(), List.of());
        NotificationLog entry = new NotificationLog();
        entry.setId(id);
        entry.setChannel(ChannelType.EMAIL);
        entry.setStatus(NotificationStatus.PROCESSING);
        entry.setRecipient(req.to());
        entry.setClientCode("acme");
        entry.setPayloadJson(objectMapper.writeValueAsString(req));
        entry.setAttempts(0);
        entry.setMaxAttempts(maxAttempts);
        entry.setCreatedAt(Instant.now());
        return entry;
    }

    private static NotificationChannel channelStub(java.util.function.Function<NotificationRequest, NotificationResult> fn) {
        return new NotificationChannel() {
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
                return fn.apply(request);
            }
        };
    }
}
