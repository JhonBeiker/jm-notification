package com.jmcode.notification.dispatch.repository;

import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.dispatch.entity.NotificationLog;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.QueryHints;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface NotificationLogRepository extends JpaRepository<NotificationLog, Long>,
        JpaSpecificationExecutor<NotificationLog> {

    /**
     * Valor de {@code jakarta.persistence.lock.timeout} que Hibernate traduce a
     * {@code FOR UPDATE SKIP LOCKED} (tanto en PostgreSQL como en H2 2.x).
     */
    String SKIP_LOCKED_TIMEOUT = "-2";

    Page<NotificationLog> findAllByCompanyId(Long companyId, Pageable pageable);

    long countByCompanyId(Long companyId);

    Optional<NotificationLog> findByCompanyIdAndIdempotencyKey(Long companyId, String idempotencyKey);

    Optional<NotificationLog> findByCompanyIsNullAndIdempotencyKey(String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = SKIP_LOCKED_TIMEOUT))
    List<NotificationLog> findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscIdAsc(
            NotificationStatus status, Instant now, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = SKIP_LOCKED_TIMEOUT))
    List<NotificationLog> findByStatusAndLastAttemptAtBefore(NotificationStatus status, Instant cutoff);
}
