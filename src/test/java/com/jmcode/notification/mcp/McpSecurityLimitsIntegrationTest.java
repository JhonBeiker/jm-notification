package com.jmcode.notification.mcp;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "notification.auth.admin-email=super-mcp-rl@jmcode.local",
        "notification.auth.admin-password=TestPassword!2026",
        "notification.auth.jwt-secret=mcp-ratelimit-test-secret-32chars!!",
        "notification.email.password-encryption-key=dGVzdC1rZXktMzItYnl0ZXMtZm9yLWFlcy1nY20hISE=",
        "notification.mcp.enabled=true",
        "notification.mcp.requests-per-minute=2",
        "notification.mcp.burst=2",
        "notification.queue.worker-enabled=false",
        "spring.datasource.url=jdbc:h2:mem:jm-notification-mcp-rl;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class McpSecurityLimitsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("POST /mcp aplica rate limiting y responde 429 con Retry-After")
    void mcpRateLimitReturns429() throws Exception {
        String loginResp = mockMvc.perform(post("/api/v1/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "super-mcp-rl@jmcode.local", "password": "TestPassword!2026"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String superToken = JsonPath.read(loginResp, "$.token");

        String keyResp = mockMvc.perform(post("/api/v1/admin/mcp-keys")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Rate Limited Key", "scopes": ["READ"]}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String mcpKey = JsonPath.read(keyResp, "$.apiKey");

        String ping = """
                {"jsonrpc":"2.0","id":1,"method":"ping"}
                """;

        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ping))
                .andExpect(status().isOk());

        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ping))
                .andExpect(status().isOk());

        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ping))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
    }
}
