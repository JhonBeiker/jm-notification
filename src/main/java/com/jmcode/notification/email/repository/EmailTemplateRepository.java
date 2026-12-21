package com.jmcode.notification.email.repository;

import com.jmcode.notification.email.entity.EmailTemplate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface EmailTemplateRepository extends JpaRepository<EmailTemplate, Long> {

    Optional<EmailTemplate> findByCompanyIdAndNameIgnoreCase(Long companyId, String name);

    /** Plantillas anteriores a las empresas: la cuenta que las usa tampoco tiene empresa. */
    Optional<EmailTemplate> findByCompanyIsNullAndNameIgnoreCase(String name);

    List<EmailTemplate> findAllByCompanyId(Long companyId);

    boolean existsByCompanyIdAndNameIgnoreCase(Long companyId, String name);

    boolean existsByCompanyIsNullAndNameIgnoreCase(String name);

    long countByCompanyId(Long companyId);

    /**
     * Actualiza {@code lastSyncedAt} sin disparar {@code @PreUpdate} para no alterar
     * {@code updatedAt} y conservar la detección de cambios pendientes tras el último push.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update EmailTemplate t set t.lastSyncedAt = :syncedAt where t.id in :ids")
    int markSyncedAt(@Param("ids") Collection<Long> ids, @Param("syncedAt") Instant syncedAt);
}
