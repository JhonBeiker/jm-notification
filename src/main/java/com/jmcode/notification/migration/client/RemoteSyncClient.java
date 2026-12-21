package com.jmcode.notification.migration.client;

import com.jmcode.notification.common.exception.ConflictException;
import com.jmcode.notification.common.exception.UpstreamServiceException;
import com.jmcode.notification.config.NotificationProperties;
import com.jmcode.notification.migration.controller.SyncInboundController;
import com.jmcode.notification.migration.dto.ConflictStrategy;
import com.jmcode.notification.migration.dto.MigrationExportBundle;
import com.jmcode.notification.migration.dto.MigrationImportReport;
import com.jmcode.notification.migration.dto.MigrationScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.Set;

/**
 * Cliente HTTP saliente para empujar paquetes de sincronización al entorno destino
 * ({@code POST {targetUrl}/api/v1/sync/import}).
 */
@Component
public class RemoteSyncClient {

    private static final Logger log = LoggerFactory.getLogger(RemoteSyncClient.class);
    private static final String PROVIDER = "sync-target";

    private final RestClient restClient;
    private final NotificationProperties properties;
    private final ObjectMapper objectMapper;

    public RemoteSyncClient(
            RestClient.Builder restClientBuilder,
            NotificationProperties properties,
            ObjectMapper objectMapper
    ) {
        this.restClient = restClientBuilder.build();
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public MigrationImportReport push(
            MigrationExportBundle bundle,
            Set<MigrationScope> include,
            ConflictStrategy conflictStrategy,
            boolean dryRun
    ) {
        NotificationProperties.Sync sync = properties.sync();
        if (!sync.enabled()) {
            throw new IllegalStateException("Outbound sync is disabled (notification.sync.enabled=false)");
        }
        if (!sync.isOutboundConfigured()) {
            throw new IllegalStateException("Outbound sync is not configured (targetUrl and targetToken are required)");
        }

        String baseUrl = sync.normalizedTargetUrl();
        URI uri = buildImportUri(baseUrl, include, conflictStrategy, dryRun);

        try {
            MigrationImportReport report = restClient.post()
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(SyncInboundController.SYNC_TOKEN_HEADER, sync.targetToken().trim())
                    .body(bundle)
                    .retrieve()
                    .body(MigrationImportReport.class);
            if (report == null) {
                throw new UpstreamServiceException(PROVIDER, HttpStatus.OK.value(),
                        "Remote sync target returned an empty response", null);
            }
            return report;
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            String remoteMessage = extractMessage(ex);
            if (status == HttpStatus.BAD_REQUEST.value()) {
                log.warn("Remote sync target rejected bundle with 400: {}", remoteMessage);
                throw new IllegalArgumentException("Remote target rejected sync: " + remoteMessage, ex);
            }
            if (status == HttpStatus.CONFLICT.value()) {
                log.warn("Remote sync target reported conflict 409: {}", remoteMessage);
                throw new ConflictException("Remote target conflict: " + remoteMessage);
            }
            log.error("Remote sync target failed with {}: {}", status, remoteMessage);
            throw new UpstreamServiceException(PROVIDER, status,
                    "Remote sync target responded " + status + ": " + remoteMessage, ex);
        } catch (ResourceAccessException ex) {
            log.error("Remote sync target unreachable at {}", baseUrl, ex);
            throw new UpstreamServiceException(PROVIDER, 0,
                    "Remote sync target is unreachable: " + ex.getMessage(), ex);
        }
    }

    private URI buildImportUri(
            String baseUrl,
            Set<MigrationScope> include,
            ConflictStrategy conflictStrategy,
            boolean dryRun
    ) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(baseUrl + "/api/v1/sync/import")
                .queryParam("conflictStrategy", conflictStrategy.name())
                .queryParam("dryRun", dryRun);
        if (include != null && !include.isEmpty()) {
            for (MigrationScope scope : include) {
                builder.queryParam("include", scope.name());
            }
        }
        return builder.build().encode().toUri();
    }

    private String extractMessage(RestClientResponseException ex) {
        String body = ex.getResponseBodyAsString();
        if (StringUtils.hasText(body)) {
            try {
                JsonNode root = objectMapper.readTree(body);
                JsonNode message = root.get("message");
                if (message != null && !message.isNull() && StringUtils.hasText(message.asText())) {
                    return message.asText();
                }
            } catch (Exception ignored) {
                // Cuerpo no JSON: devolvemos texto crudo acotado.
            }
            return body.length() > 300 ? body.substring(0, 300) : body;
        }
        return ex.getStatusText();
    }
}
