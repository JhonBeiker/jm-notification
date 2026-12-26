package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationChannel;
import com.jmcode.notification.channel.NotificationRequest;
import com.jmcode.notification.channel.NotificationResult;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.common.exception.ChannelNotFoundException;
import com.jmcode.notification.common.exception.ConflictException;
import com.jmcode.notification.common.web.RequestIdFilter;
import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.company.service.CompanyScope;
import com.jmcode.notification.config.NotificationProperties;
import com.jmcode.notification.dispatch.config.CircuitBreakerProperties;
import com.jmcode.notification.dispatch.entity.NotificationLog;
import com.jmcode.notification.dispatch.repository.NotificationLogRepository;
import com.jmcode.notification.security.entity.ApiClient;
import com.jmcode.notification.security.model.AuthPrincipal;
import com.jmcode.notification.security.model.Role;
import jakarta.annotation.PreDestroy;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Cola persistente de notificaciones sobre la tabla {@code notifications} con reintentos
 * y backoff exponencial. Las llamadas a proveedores externos se ejecutan fuera de la
 * transacción de BD para no retener conexiones JDBC mientras responde SMTP/Telegram/GOWA.
 */
@Service
public class NotificationQueueService {

    private static final Logger log = LoggerFactory.getLogger(NotificationQueueService.class);

    private static final int MAX_RECIPIENT_LENGTH = 255;
    private static final int MAX_SUBJECT_LENGTH = 255;
    private static final int MAX_CLIENT_CODE_LENGTH = 64;
    private static final int MAX_TEMPLATE_NAME_LENGTH = 128;
    private static final int MAX_PROVIDER_MESSAGE_ID_LENGTH = 255;
    private static final int MAX_DETAIL_LENGTH = 1000;

    private static final String REQUEST_ID_METADATA_KEY = "_requestId";
    private static final String MDC_NOTIFICATION_ID = "notificationId";

    private final Map<ChannelType, NotificationChannel> channels;
    private final NotificationLogRepository repository;
    private final CompanyScope companyScope;
    private final NotificationProperties properties;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final ProviderCircuitBreaker circuitBreaker;
    private final NotificationMetrics metrics;
    private final WebhookUrlValidator webhookUrlValidator;
    private final DeliveryWebhookDispatcher webhookDispatcher;
    private final ExecutorService deliveryExecutor;
    private final int deliveryConcurrency;

    public NotificationQueueService(
            List<NotificationChannel> channelList,
            NotificationLogRepository repository,
            CompanyScope companyScope,
            NotificationProperties properties,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate
    ) {
        this(channelList, repository, companyScope, properties, objectMapper, transactionTemplate,
                new ProviderCircuitBreaker(new CircuitBreakerProperties(false, 5, Duration.ofSeconds(30), 1)),
                null, null, null);
    }

    public NotificationQueueService(
            List<NotificationChannel> channelList,
            NotificationLogRepository repository,
            CompanyScope companyScope,
            NotificationProperties properties,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            ProviderCircuitBreaker circuitBreaker
    ) {
        this(channelList, repository, companyScope, properties, objectMapper, transactionTemplate,
                circuitBreaker, null, null, null);
    }

    @Autowired
    public NotificationQueueService(
            List<NotificationChannel> channelList,
            NotificationLogRepository repository,
            CompanyScope companyScope,
            NotificationProperties properties,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            ProviderCircuitBreaker circuitBreaker,
            NotificationMetrics metrics,
            WebhookUrlValidator webhookUrlValidator,
            DeliveryWebhookDispatcher webhookDispatcher
    ) {
        Map<ChannelType, NotificationChannel> byType = new EnumMap<>(ChannelType.class);
        for (NotificationChannel channel : channelList) {
            byType.put(channel.supports(), channel);
        }
        this.channels = Map.copyOf(byType);
        this.repository = repository;
        this.companyScope = companyScope;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
        this.circuitBreaker = circuitBreaker;
        this.metrics = metrics;
        this.webhookUrlValidator = webhookUrlValidator;
        this.webhookDispatcher = webhookDispatcher;
        this.deliveryConcurrency = Math.max(1, properties.queue().deliveryConcurrency());
        this.deliveryExecutor = this.deliveryConcurrency > 1 ? createDeliveryExecutor(this.deliveryConcurrency) : null;
    }

    private static ExecutorService createDeliveryExecutor(int concurrency) {
        AtomicInteger threadIndex = new AtomicInteger(1);
        return Executors.newFixedThreadPool(concurrency, runnable -> {
            Thread thread = new Thread(runnable, "notification-delivery-" + threadIndex.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });
    }

    @PreDestroy
    void shutdownDeliveryExecutor() {
        if (deliveryExecutor == null) {
            return;
        }
        deliveryExecutor.shutdown();
        try {
            if (!deliveryExecutor.awaitTermination(30, TimeUnit.SECONDS)) {
                deliveryExecutor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            deliveryExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /** Encola una notificación para envío asíncrono con el límite de reintentos configurado. */
    public NotificationLog enqueue(NotificationRequest request) {
        return enqueue(request, null, null);
    }

    /**
     * Encola una notificación para envío asíncrono. Si se indica {@code idempotencyKey} y ya existe
     * una notificación para la misma empresa y clave, devuelve la existente sin crear duplicados.
     */
    public NotificationLog enqueue(NotificationRequest request, String rawIdempotencyKey) {
        return enqueue(request, rawIdempotencyKey, null);
    }

    /**
     * Encola una notificación para envío asíncrono con soporte opcional de {@code idempotencyKey}
     * y {@code callbackUrl} (validada contra SSRF; si se omite, hereda la configurada en el {@code ApiClient}).
     */
    public NotificationLog enqueue(NotificationRequest request, String rawIdempotencyKey, String rawCallbackUrl) {
        resolveChannel(request.channel());
        String idempotencyKey = NotificationLogService.normalizeIdempotencyKey(rawIdempotencyKey);
        Company owner = companyScope.resolveOwner(null);
        ResolvedCallback callback = resolveCallback(rawCallbackUrl);

        if (idempotencyKey != null) {
            Optional<NotificationLog> existing = findByOwnerAndIdempotencyKey(owner, idempotencyKey);
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        try {
            return transactionTemplate.execute(status -> {
                Instant now = Instant.now();
                NotificationLog entry = new NotificationLog();
                entry.setCompany(owner);
                entry.setChannel(request.channel());
                entry.setStatus(NotificationStatus.QUEUED);
                entry.setRecipient(truncate(request.to(), MAX_RECIPIENT_LENGTH));
                entry.setSubject(truncate(request.subject(), MAX_SUBJECT_LENGTH));
                entry.setClientCode(truncate(request.effectiveClientCode(), MAX_CLIENT_CODE_LENGTH));
                entry.setTemplateName(truncate(request.templateName(), MAX_TEMPLATE_NAME_LENGTH));
                entry.setIdempotencyKey(idempotencyKey);
                entry.setDetail("Queued for delivery");
                entry.setPayloadJson(serializePayload(attachRequestIdIfPresent(request)));
                entry.setCallbackUrl(callback.url());
                entry.setCallbackSecret(callback.secret());
                entry.setAttempts(0);
                entry.setMaxAttempts(Math.max(1, properties.queue().maxAttempts()));
                entry.setNextAttemptAt(now);
                entry.setCreatedAt(now);
                return repository.saveAndFlush(entry);
            });
        } catch (DataIntegrityViolationException ex) {
            if (idempotencyKey != null) {
                return findByOwnerAndIdempotencyKey(owner, idempotencyKey).orElseThrow(() -> ex);
            }
            throw ex;
        }
    }

    private ResolvedCallback resolveCallback(String rawCallbackUrl) {
        ApiClient currentClient = currentApiClient();
        String effectiveUrl = StringUtils.hasText(rawCallbackUrl)
                ? rawCallbackUrl.trim()
                : (currentClient != null && StringUtils.hasText(currentClient.getWebhookUrl())
                        ? currentClient.getWebhookUrl().trim()
                        : null);
        if (!StringUtils.hasText(effectiveUrl)) {
            return new ResolvedCallback(null, null);
        }
        if (webhookUrlValidator != null) {
            webhookUrlValidator.validate(effectiveUrl);
        }
        String secret = currentClient != null && StringUtils.hasText(currentClient.getWebhookSecret())
                ? currentClient.getWebhookSecret()
                : null;
        return new ResolvedCallback(effectiveUrl, secret);
    }

    private static ApiClient currentApiClient() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof ApiClient client) {
            return client;
        }
        return null;
    }

    private record ResolvedCallback(String url, String secret) {
    }

    private Optional<NotificationLog> findByOwnerAndIdempotencyKey(Company owner, String idempotencyKey) {
        if (owner == null) {
            return repository.findByCompanyIsNullAndIdempotencyKey(idempotencyKey);
        }
        return repository.findByCompanyIdAndIdempotencyKey(owner.getId(), idempotencyKey);
    }

    /**
     * Reencola manualmente una notificación en estado {@code FAILED} si conserva su payload.
     * Respeta el aislamiento multi-empresa ({@code 403} si es de otra empresa).
     */
    @Transactional
    public NotificationLog retry(Long id) {
        NotificationLog entry = repository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Notification not found with id=" + id));
        companyScope.assertCanAccess(entry.getCompany());

        if (entry.getStatus() != NotificationStatus.FAILED) {
            throw new ConflictException("Only FAILED notifications can be retried (current status: " + entry.getStatus() + ")");
        }
        if (!StringUtils.hasText(entry.getPayloadJson())) {
            throw new ConflictException("Notification id=" + id + " has no stored payload available for retry");
        }

        entry.setStatus(NotificationStatus.QUEUED);
        entry.setMaxAttempts(Math.max(entry.getMaxAttempts(), entry.getAttempts() + 1));
        entry.setNextAttemptAt(Instant.now());
        entry.setDetail("Queued for manual retry");
        return repository.save(entry);
    }

    /**
     * Recupera trabajos atascados en {@code PROCESSING}, reclama hasta {@code batchSize}
     * notificaciones vencidas usando {@code FOR UPDATE SKIP LOCKED} y las entrega en paralelo
     * (hasta {@code deliveryConcurrency} hilos). Devuelve cuántas se procesaron.
     */
    public int processPendingBatch() {
        recoverStaleProcessing();
        List<Long> claimedIds = claimDueJobs();
        if (claimedIds.isEmpty()) {
            return 0;
        }
        if (deliveryExecutor == null || claimedIds.size() == 1) {
            for (Long id : claimedIds) {
                deliver(id);
            }
            return claimedIds.size();
        }
        List<CompletableFuture<Void>> futures = claimedIds.stream()
                .map(id -> CompletableFuture.runAsync(() -> deliver(id), deliveryExecutor))
                .toList();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        return claimedIds.size();
    }

    /**
     * Si el proceso cayó a mitad de un envío, las filas que llevan más de
     * {@code processingTimeout} en {@code PROCESSING} vuelven a {@code QUEUED}.
     */
    void recoverStaleProcessing() {
        Instant cutoff = Instant.now().minus(properties.queue().processingTimeout());
        transactionTemplate.executeWithoutResult(status -> {
            List<NotificationLog> stale = repository.findByStatusAndLastAttemptAtBefore(NotificationStatus.PROCESSING, cutoff);
            if (stale.isEmpty()) {
                return;
            }
            Instant now = Instant.now();
            for (NotificationLog entry : stale) {
                entry.setStatus(NotificationStatus.QUEUED);
                entry.setNextAttemptAt(now);
                entry.setDetail("Recovered from stale PROCESSING state");
            }
            repository.saveAll(stale);
            log.warn("Recovered {} stale PROCESSING notification(s) back to QUEUED", stale.size());
        });
    }

    List<Long> claimDueJobs() {
        int batchSize = Math.max(1, properties.queue().batchSize());
        List<Long> ids = transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            List<NotificationLog> due = repository
                    .findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscIdAsc(
                            NotificationStatus.QUEUED, now, PageRequest.of(0, batchSize));
            if (due.isEmpty()) {
                return List.of();
            }
            for (NotificationLog entry : due) {
                entry.setStatus(NotificationStatus.PROCESSING);
                entry.setLastAttemptAt(now);
            }
            repository.saveAll(due);
            return due.stream().map(NotificationLog::getId).toList();
        });
        return ids == null ? List.of() : ids;
    }

    void deliver(Long id) {
        NotificationLog snapshot = repository.findById(id).orElse(null);
        if (snapshot == null || snapshot.getStatus() != NotificationStatus.PROCESSING) {
            return;
        }

        NotificationRequest request;
        try {
            request = deserializePayload(snapshot.getPayloadJson());
        } catch (RuntimeException ex) {
            log.error("Failed to deserialize payload for queued notification id={}", id, ex);
            markTerminalFailure(id, "Corrupted notification payload: " + ex.getMessage());
            return;
        }

        NotificationChannel channel;
        try {
            channel = resolveChannel(snapshot.getChannel());
        } catch (ChannelNotFoundException ex) {
            markTerminalFailure(id, ex.getMessage());
            return;
        }

        String previousRequestId = MDC.get(RequestIdFilter.MDC_KEY);
        String propagatedRequestId = request.metadata() != null ? request.metadata().get(REQUEST_ID_METADATA_KEY) : null;
        if (StringUtils.hasText(propagatedRequestId)) {
            MDC.put(RequestIdFilter.MDC_KEY, propagatedRequestId);
        }
        MDC.put(MDC_NOTIFICATION_ID, String.valueOf(id));
        long startedNanos = System.nanoTime();
        NotificationResult result;
        boolean retryable;
        try {
            try {
                result = circuitBreaker.execute(channel.supports(), request,
                        () -> sendWithCompanyScope(snapshot.getCompany(), channel, request));
                retryable = result.retryable();
            } catch (AccessDeniedException ex) {
                // Un clientCode de otra empresa no se arregla reintentando: fallo definitivo.
                result = NotificationResult.permanentFailure(snapshot.getChannel(), snapshot.getRecipient(), ex.getMessage());
                retryable = false;
            } catch (RuntimeException ex) {
                log.error("Unexpected error delivering queued notification id={}", id, ex);
                result = NotificationResult.failed(snapshot.getChannel(), snapshot.getRecipient(), ex.getMessage());
                retryable = true;
            }

            if (metrics != null) {
                metrics.recordDelivery(snapshot.getChannel(), result.status(), "async",
                        Duration.ofNanos(System.nanoTime() - startedNanos));
            }
            finalizeAttempt(id, result, retryable);
        } finally {
            MDC.remove(MDC_NOTIFICATION_ID);
            if (previousRequestId != null) {
                MDC.put(RequestIdFilter.MDC_KEY, previousRequestId);
            } else {
                MDC.remove(RequestIdFilter.MDC_KEY);
            }
        }
    }

    private NotificationResult sendWithCompanyScope(Company company, NotificationChannel channel, NotificationRequest request) {
        if (company == null) {
            return channel.send(request);
        }
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext scoped = SecurityContextHolder.createEmptyContext();
        AuthPrincipal principal = new AuthPrincipal(0L, "notification-worker", Role.ADMIN, company.getId());
        scoped.setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        SecurityContextHolder.setContext(scoped);
        try {
            return channel.send(request);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private void finalizeAttempt(Long id, NotificationResult result, boolean retryable) {
        NotificationLog terminalEntry = transactionTemplate.execute(txStatus -> {
            NotificationLog entry = repository.findById(id).orElse(null);
            if (entry == null) {
                return null;
            }
            Instant now = Instant.now();
            int nextAttemptNumber = entry.getAttempts() + 1;
            entry.setAttempts(nextAttemptNumber);
            entry.setLastAttemptAt(now);
            entry.setProviderMessageId(truncate(result.providerMessageId(), MAX_PROVIDER_MESSAGE_ID_LENGTH));
            entry.setDetail(truncate(result.detail(), MAX_DETAIL_LENGTH));

            boolean terminal;
            if (result.status() == NotificationStatus.SENT || result.status() == NotificationStatus.SKIPPED) {
                entry.setStatus(result.status());
                entry.setNextAttemptAt(null);
                // Ya no hace falta conservar el payload (ni posibles adjuntos base64) una vez entregada.
                entry.setPayloadJson(null);
                terminal = true;
            } else if (retryable && nextAttemptNumber < entry.getMaxAttempts()) {
                Duration backoff = computeBackoff(nextAttemptNumber);
                entry.setStatus(NotificationStatus.QUEUED);
                entry.setNextAttemptAt(now.plus(backoff));
                if (metrics != null) {
                    metrics.recordRetry(entry.getChannel());
                }
                log.warn("Notification id={} failed on attempt {}/{}; retrying in {}: {}",
                        id, nextAttemptNumber, entry.getMaxAttempts(), backoff, result.detail());
                terminal = false;
            } else {
                entry.setStatus(NotificationStatus.FAILED);
                entry.setNextAttemptAt(null);
                log.error("Notification id={} permanently FAILED after {}/{} attempt(s): {}",
                        id, nextAttemptNumber, entry.getMaxAttempts(), result.detail());
                terminal = true;
            }
            NotificationLog saved = repository.save(entry);
            return terminal ? saved : null;
        });
        if (terminalEntry != null && webhookDispatcher != null) {
            webhookDispatcher.dispatch(terminalEntry);
        }
    }

    private void markTerminalFailure(Long id, String detail) {
        NotificationLog terminalEntry = transactionTemplate.execute(txStatus -> repository.findById(id).map(entry -> {
            entry.setAttempts(entry.getAttempts() + 1);
            entry.setLastAttemptAt(Instant.now());
            entry.setStatus(NotificationStatus.FAILED);
            entry.setNextAttemptAt(null);
            entry.setDetail(truncate(detail, MAX_DETAIL_LENGTH));
            return repository.save(entry);
        }).orElse(null));
        if (terminalEntry != null && webhookDispatcher != null) {
            webhookDispatcher.dispatch(terminalEntry);
        }
    }

    /** Backoff exponencial: initialBackoff * 2^(failedAttempt - 1), acotado por maxBackoff. */
    Duration computeBackoff(int failedAttempt) {
        Duration initial = properties.queue().initialBackoff();
        Duration max = properties.queue().maxBackoff();
        long initialMillis = Math.max(0L, initial.toMillis());
        long maxMillis = Math.max(initialMillis, max.toMillis());
        if (initialMillis == 0L) {
            return Duration.ZERO;
        }
        int shift = Math.min(Math.max(0, failedAttempt - 1), 30);
        long multiplier = 1L << shift;
        long candidate = initialMillis > maxMillis / multiplier ? maxMillis : initialMillis * multiplier;
        return Duration.ofMillis(Math.min(candidate, maxMillis));
    }

    private NotificationChannel resolveChannel(ChannelType type) {
        NotificationChannel channel = channels.get(type);
        if (channel == null) {
            throw new ChannelNotFoundException(type);
        }
        return channel;
    }

    private static NotificationRequest attachRequestIdIfPresent(NotificationRequest request) {
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (!StringUtils.hasText(requestId)) {
            return request;
        }
        Map<String, String> metadata = new LinkedHashMap<>(request.metadata() == null ? Map.of() : request.metadata());
        metadata.putIfAbsent(REQUEST_ID_METADATA_KEY, requestId);
        return new NotificationRequest(
                request.channel(),
                request.to(),
                request.subject(),
                request.message(),
                request.clientCode(),
                metadata,
                request.templateName(),
                request.variables(),
                request.attachments()
        );
    }

    private String serializePayload(NotificationRequest request) {
        return objectMapper.writeValueAsString(request);
    }

    private NotificationRequest deserializePayload(String json) {
        if (!StringUtils.hasText(json)) {
            throw new IllegalStateException("Empty payload");
        }
        return objectMapper.readValue(json, NotificationRequest.class);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}
