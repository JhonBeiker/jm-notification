package com.jmcode.notification.dispatch.entity;

import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.company.entity.Company;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;

import java.time.Instant;

@Entity
@Table(
        name = "notifications",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_notification_company_idempotency_key", columnNames = {"company_id", "idempotency_key"})
        },
        indexes = {
                @Index(name = "idx_notification_company", columnList = "company_id"),
                @Index(name = "idx_notification_created_at", columnList = "created_at"),
                @Index(name = "idx_notification_company_created_at", columnList = "company_id, created_at"),
                @Index(name = "idx_notification_company_status", columnList = "company_id, status"),
                @Index(name = "idx_notification_company_channel", columnList = "company_id, channel"),
                @Index(name = "idx_notification_status_next_attempt", columnList = "status, next_attempt_at")
        }
)
@Getter
@Setter
@NoArgsConstructor
public class NotificationLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Empresa propietaria del envío. EAGER porque los DTO la leen fuera de la transacción
     * ({@code open-in-view} está apagado).
     */
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "company_id")
    private Company company;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 32)
    private ChannelType channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private NotificationStatus status;

    @Column(name = "recipient", nullable = false, length = 255)
    private String recipient;

    @Column(name = "subject", length = 255)
    private String subject;

    @Column(name = "client_code", length = 64)
    private String clientCode;

    @Column(name = "template_name", length = 128)
    private String templateName;

    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    @Column(name = "provider_message_id", length = 255)
    private String providerMessageId;

    @Column(name = "detail", length = 1000)
    private String detail;

    /**
     * Payload serializado del {@code NotificationRequest} mientras el envío esté en cola o
     * fallido (permite reintentos automáticos y manuales). Se limpia al completarse.
     */
    @Column(name = "payload_json", columnDefinition = "TEXT")
    private String payloadJson;

    @Column(name = "callback_url", length = 512)
    private String callbackUrl;

    /** Secreto HMAC-SHA256 cifrado en reposo (heredado del ApiClient). */
    @Column(name = "callback_secret", length = 512)
    private String callbackSecret;

    @Column(name = "attempts", nullable = false)
    @ColumnDefault("0")
    private int attempts = 0;

    @Column(name = "max_attempts", nullable = false)
    @ColumnDefault("1")
    private int maxAttempts = 1;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "last_attempt_at")
    private Instant lastAttemptAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Version
    @Column(name = "version")
    @ColumnDefault("0")
    private Long version = 0L;

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }
}
