package com.jmcode.notification.mcp.repository;

import com.jmcode.notification.mcp.entity.McpApiKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface McpApiKeyRepository extends JpaRepository<McpApiKey, Long> {

    Optional<McpApiKey> findByKeyHash(String keyHash);

    List<McpApiKey> findAllByCompanyId(Long companyId);

    boolean existsByCompanyIdAndNameIgnoreCase(Long companyId, String name);

    boolean existsByCompanyIsNullAndNameIgnoreCase(String name);

    long countByCompanyId(Long companyId);

    long countByActiveTrue();

    @Modifying
    @Query("update McpApiKey k set k.lastUsedAt = :usedAt where k.id = :id")
    void touchLastUsed(@Param("id") Long id, @Param("usedAt") Instant usedAt);
}
