package com.jmcode.notification.security.filter;

import com.jmcode.notification.common.web.ApiError;
import com.jmcode.notification.config.NotificationProperties;
import com.jmcode.notification.mcp.model.McpPrincipal;
import com.jmcode.notification.security.entity.ApiClient;
import com.jmcode.notification.security.service.RateLimiterService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Map;

/**
 * Aplica rate limiting a:
 * <ul>
 *     <li>{@code POST /api/v1/admin/auth/login}: por IP de origen (protección contra fuerza bruta).</li>
 *     <li>{@code /api/v1/notifications/**}: por empresa (o API Key si es legacy sin empresa) una vez autenticada.</li>
 * </ul>
 * Cuando se excede el límite responde {@code 429 Too Many Requests} con {@code Retry-After} y {@link ApiError}.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    public static final String RATE_LIMIT_REMAINING_HEADER = "X-RateLimit-Remaining";
    private static final String LOGIN_PATH = "/api/v1/admin/auth/login";
    private static final String NOTIFICATIONS_PREFIX = "/api/v1/notifications";
    private static final String MCP_PREFIX = "/mcp";

    private final RateLimiterService rateLimiter;
    private final NotificationProperties properties;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(RateLimiterService rateLimiter, NotificationProperties properties, ObjectMapper objectMapper) {
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!rateLimiter.isEnabled()) {
            chain.doFilter(request, response);
            return;
        }

        String path = request.getRequestURI();
        RateLimiterService.Decision decision = null;

        if (HttpMethod.POST.matches(request.getMethod()) && LOGIN_PATH.equals(path)) {
            decision = rateLimiter.tryConsumeLogin(resolveClientIp(request));
        } else if (path.equals(NOTIFICATIONS_PREFIX) || path.startsWith(NOTIFICATIONS_PREFIX + "/")) {
            String apiKeyBucket = resolveApiClientBucket();
            if (apiKeyBucket != null) {
                decision = rateLimiter.tryConsumeApi(apiKeyBucket);
            }
        } else if (path.equals(MCP_PREFIX) || path.startsWith(MCP_PREFIX + "/")) {
            String mcpBucket = resolveMcpBucket();
            if (mcpBucket != null) {
                NotificationProperties.Mcp mcp = properties.mcp();
                decision = rateLimiter.tryConsumeMcp(mcpBucket, mcp.burst(), mcp.requestsPerMinute());
            }
        }

        if (decision != null) {
            if (!decision.allowed()) {
                writeTooManyRequests(response, path, decision.retryAfterSeconds());
                return;
            }
            if (decision.remaining() != Long.MAX_VALUE) {
                response.setHeader(RATE_LIMIT_REMAINING_HEADER, String.valueOf(decision.remaining()));
            }
        }

        chain.doFilter(request, response);
    }

    private String resolveApiClientBucket() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof ApiClient client)) {
            return null;
        }
        if (client.getCompany() != null && client.getCompany().getId() != null) {
            return "company:" + client.getCompany().getId();
        }
        return "client:" + client.getId();
    }

    private String resolveMcpBucket() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof McpPrincipal mcp)) {
            return null;
        }
        if (mcp.companyId() != null) {
            return "company:" + mcp.companyId();
        }
        return "key:" + mcp.keyId();
    }

    private static String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            int comma = forwarded.indexOf(',');
            String first = (comma >= 0 ? forwarded.substring(0, comma) : forwarded).trim();
            if (!first.isEmpty()) {
                return first;
            }
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }

    private void writeTooManyRequests(HttpServletResponse response, String path, long retryAfterSeconds)
            throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        response.setHeader(RATE_LIMIT_REMAINING_HEADER, "0");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        ApiError body = ApiError.of(
                HttpStatus.TOO_MANY_REQUESTS.value(),
                "Too Many Requests",
                "Rate limit exceeded. Try again later.",
                path,
                Map.of()
        );
        objectMapper.writeValue(response.getWriter(), body);
    }
}
