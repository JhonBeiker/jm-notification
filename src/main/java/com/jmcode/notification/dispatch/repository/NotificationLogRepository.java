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
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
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

    long countByStatus(NotificationStatus status);

    long countByStatusAndLastAttemptAtBefore(NotificationStatus status, Instant cutoff);

    Optional<NotificationLog> findByCompanyIdAndIdempotencyKey(Long companyId, String idempotencyKey);

    Optional<NotificationLog> findByCompanyIsNullAndIdempotencyKey(String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = SKIP_LOCKED_TIMEOUT))
    List<NotificationLog> findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscIdAsc(
            NotificationStatus status, Instant now, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = SKIP_LOCKED_TIMEOUT))
    List<NotificationLog> findByStatusAndLastAttemptAtBefore(NotificationStatus status, Instant cutoff);

    @Query("select n.id from NotificationLog n "
            + "where n.status = :status and n.payloadJson is not null and n.createdAt < :cutoff "
            + "order by n.createdAt asc, n.id asc")
    List<Long> findIdsWithExpiredPayload(
            @Param("status") NotificationStatus status,
            @Param("cutoff") Instant cutoff,
            Pageable pageable);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update NotificationLog n set n.payloadJson = null where n.id in :ids")
    int clearPayloadByIds(@Param("ids") Collection<Long> ids);

    @Query("select n.id from NotificationLog n "
            + "where n.status in :statuses and n.createdAt < :cutoff "
            + "order by n.createdAt asc, n.id asc")
    List<Long> findIdsByStatusInAndCreatedAtBefore(
            @Param("statuses") Collection<NotificationStatus> statuses,
            @Param("cutoff") Instant cutoff,
            Pageable pageable);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from NotificationLog n where n.id in :ids")
    int deleteByIdIn(@Param("ids") Collection<Long> ids);
}
