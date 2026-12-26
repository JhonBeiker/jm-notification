package com.jmcode.notification.security.service;

import com.jmcode.notification.company.service.CompanyScope;
import com.jmcode.notification.security.entity.ApiClient;
import com.jmcode.notification.security.repository.ApiClientRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApiClientServiceTest {

    private ApiClientRepository repository;
    private ApiKeyGenerator apiKeyGenerator;
    private CompanyScope companyScope;
    private TransactionTemplate transactionTemplate;
    private AtomicReference<Instant> currentInstant;
    private ApiClientService service;

    @BeforeEach
    void setUp() {
        repository = mock(ApiClientRepository.class);
        apiKeyGenerator = new ApiKeyGenerator();
        companyScope = mock(CompanyScope.class);
        transactionTemplate = mock(TransactionTemplate.class);
        doAnswer(inv -> {
            Consumer<TransactionStatus> cb = inv.getArgument(0);
            cb.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());

        currentInstant = new AtomicReference<>(Instant.parse("2026-01-01T10:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };

        service = new ApiClientService(
                repository,
                apiKeyGenerator,
                companyScope,
                transactionTemplate,
                Duration.ofMinutes(2),
                mutableClock
        );
    }

    @Test
    void debouncesRepeatedTouchesWithinWindow() {
        service.touchLastUsedDebounced(42L);
        currentInstant.set(Instant.parse("2026-01-01T10:00:30Z"));
        service.touchLastUsedDebounced(42L);
        currentInstant.set(Instant.parse("2026-01-01T10:01:59Z"));
        service.touchLastUsedDebounced(42L);

        verify(repository, times(1)).touchLastUsed(eq(42L), eq(Instant.parse("2026-01-01T10:00:00Z")));
        verify(transactionTemplate, times(1)).executeWithoutResult(any());
    }

    @Test
    void persistsAgainAfterDebounceWindowElapses() {
        service.touchLastUsedDebounced(42L);
        currentInstant.set(Instant.parse("2026-01-01T10:02:00Z"));
        service.touchLastUsedDebounced(42L);

        verify(repository, times(1)).touchLastUsed(eq(42L), eq(Instant.parse("2026-01-01T10:00:00Z")));
        verify(repository, times(1)).touchLastUsed(eq(42L), eq(Instant.parse("2026-01-01T10:02:00Z")));
    }

    @Test
    void concurrentRequestsTriggerSingleUpdate() throws InterruptedException {
        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        service.touchLastUsedDebounced(7L);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            done.await(5, TimeUnit.SECONDS);
        }

        verify(repository, times(1)).touchLastUsed(eq(7L), any());
    }

    @Test
    void rotateKeyClearsDebounceCache() {
        ApiClient client = new ApiClient();
        client.setId(99L);
        when(repository.findById(99L)).thenReturn(Optional.of(client));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.touchLastUsedDebounced(99L);
        service.rotateKey(99L);
        currentInstant.set(Instant.parse("2026-01-01T10:00:10Z"));
        service.touchLastUsedDebounced(99L);

        verify(repository, times(2)).touchLastUsed(eq(99L), any());
    }
}
