package com.jmcode.notification.mcp;

import com.jayway.jsonpath.JsonPath;
import com.jmcode.notification.mcp.entity.McpApiKey;
import com.jmcode.notification.mcp.repository.McpApiKeyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "notification.email.enabled=true",
        "notification.auth.admin-email=super-mcp@jmcode.local",
        "notification.auth.admin-password=TestPassword!2026",
        "notification.auth.jwt-secret=mcp-integration-test-secret-32chars!",
        "notification.email.password-encryption-key=dGVzdC1rZXktMzItYnl0ZXMtZm9yLWFlcy1nY20hISE=",
        "notification.mcp.enabled=true",
        "notification.mcp.requests-per-minute=600",
        "notification.mcp.burst=600",
        "notification.queue.worker-enabled=false",
        "spring.datasource.url=jdbc:h2:mem:jm-notification-mcp;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class McpIntegrationTest {

    private static final String ADMIN_A_EMAIL = "admin-mcp-a@empresa.local";
    private static final String ADMIN_A_PASSWORD = "AdminMcpA!2026";
    private static final String ADMIN_B_EMAIL = "admin-mcp-b@empresa.local";
    private static final String ADMIN_B_PASSWORD = "AdminMcpB!2026";

    private static boolean seeded;
    private static long companyAId;
    private static long companyBId;
    private static long templateBId;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private McpApiKeyRepository mcpApiKeyRepository;

    private String superToken;
    private String adminAToken;
    private String adminBToken;

    @BeforeEach
    void setUp() throws Exception {
        superToken = login("super-mcp@jmcode.local", "TestPassword!2026");
        if (!seeded) {
            companyAId = createCompany("mcp-a", "MCP Company A");
            companyBId = createCompany("mcp-b", "MCP Company B");
            createAdmin(ADMIN_A_EMAIL, ADMIN_A_PASSWORD, companyAId);
            createAdmin(ADMIN_B_EMAIL, ADMIN_B_PASSWORD, companyBId);
            templateBId = createEmailTemplate(superToken, companyBId, "privada-b", "Secreta B", "<p>Solo B</p>");
            seeded = true;
        }
        adminAToken = login(ADMIN_A_EMAIL, ADMIN_A_PASSWORD);
        adminBToken = login(ADMIN_B_EMAIL, ADMIN_B_PASSWORD);
    }

    @Test
    @DisplayName("CRUD admin de /api/v1/admin/mcp-keys respeta aislamiento por empresa, rotacion y revocacion")
    void adminCrudEnforcesCompanyIsolationAndLifecycle() throws Exception {
        String createResp = mockMvc.perform(post("/api/v1/admin/mcp-keys")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Cursor Agent A",
                                  "description": "Gestion plantillas",
                                  "scopes": ["READ", "WRITE"]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.apiKey").isString())
                .andExpect(jsonPath("$.mcpEndpointPath").value("/mcp"))
                .andExpect(jsonPath("$.key.companyId").value(companyAId))
                .andReturn().getResponse().getContentAsString();

        Number keyIdNum = JsonPath.read(createResp, "$.key.id");
        long keyId = keyIdNum.longValue();
        String plainKey = JsonPath.read(createResp, "$.apiKey");
        assertThat(plainKey).startsWith("jmm_");

        // ADMIN B no puede rotar ni borrar la key de empresa A
        mockMvc.perform(post("/api/v1/admin/mcp-keys/{id}/rotate", keyId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBToken))
                .andExpect(status().isForbidden());

        // ADMIN A no puede crear key con scope ADMIN
        mockMvc.perform(post("/api/v1/admin/mcp-keys")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Escalated Key",
                                  "scopes": ["READ", "ADMIN"]
                                }
                                """))
                .andExpect(status().isForbidden());

        // Desactivar key la invalida en /mcp
        mockMvc.perform(patch("/api/v1/admin/mcp-keys/{id}/active", keyId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"active": false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + plainKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":1,"method":"ping"}
                                """))
                .andExpect(status().isUnauthorized());

        // Revocar
        mockMvc.perform(delete("/api/v1/admin/mcp-keys/{id}", keyId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("POST /mcp rechaza peticiones sin token, token invalido o clave expirada con 401")
    void mcpEndpointRejectsInvalidAndExpiredKeys() throws Exception {
        mockMvc.perform(post("/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":1,"method":"initialize"}
                                """))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer jmm_invalid_key_value")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":1,"method":"initialize"}
                                """))
                .andExpect(status().isUnauthorized());

        // Clave expirada en BD
        String resp = createMcpKey(adminAToken, "Expiring Key", null, List.of("READ"));
        long id = ((Number) JsonPath.read(resp, "$.key.id")).longValue();
        String key = JsonPath.read(resp, "$.apiKey");
        McpApiKey entity = mcpApiKeyRepository.findById(id).orElseThrow();
        entity.setExpiresAt(Instant.now().minusSeconds(30));
        mcpApiKeyRepository.save(entity);

        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":1,"method":"ping"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Flujo MCP completo: initialize, tools/list filtrado, crear/editar/previsualizar plantilla y aislamiento entre empresas")
    void mcpFullFlowAndCrossCompanyIsolation() throws Exception {
        String keyResp = createMcpKey(adminAToken, "Full Flow Agent A", null, List.of("READ", "WRITE"));
        String mcpKey = JsonPath.read(keyResp, "$.apiKey");

        // 1. initialize
        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jsonrpc").value("2.0"))
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-03-26"))
                .andExpect(jsonPath("$.result.serverInfo.name").value("jm-notification"));

        // 2. notifications/initialized -> 202
        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","method":"notifications/initialized"}
                                """))
                .andExpect(status().isAccepted());

        // 3. tools/list: incluye create_email_template pero NO send_notification ni create_company
        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools[*].name", hasItem("create_email_template")))
                .andExpect(jsonPath("$.result.tools[*].name", hasItem("preview_email_template")))
                .andExpect(jsonPath("$.result.tools[*].name", not(hasItem("send_notification"))))
                .andExpect(jsonPath("$.result.tools[*].name", not(hasItem("create_company"))));

        // 4. tools/call create_email_template
        String createToolResp = mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc": "2.0",
                                  "id": 3,
                                  "method": "tools/call",
                                  "params": {
                                    "name": "create_email_template",
                                    "arguments": {
                                      "name": "mcp-bienvenida",
                                      "subject": "Hola {{nombre}}",
                                      "content": "<h1>Bienvenido {{nombre}} a {{empresa}}</h1>"
                                    }
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andReturn().getResponse().getContentAsString();

        String createdText = JsonPath.read(createToolResp, "$.result.content[0].text");
        JsonNode createdTemplate = objectMapper.readTree(createdText);
        long templateId = createdTemplate.get("id").longValue();
        assertThat(createdTemplate.get("companyId").longValue()).isEqualTo(companyAId);
        assertThat(createdTemplate.get("contentType").asString()).isEqualTo("html");

        // 5. tools/call preview_email_template
        String previewResp = mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc": "2.0",
                                  "id": 4,
                                  "method": "tools/call",
                                  "params": {
                                    "name": "preview_email_template",
                                    "arguments": {
                                      "id": %d,
                                      "variables": {"nombre": "Ana"}
                                    }
                                  }
                                }
                                """.formatted(templateId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andReturn().getResponse().getContentAsString();

        JsonNode preview = objectMapper.readTree((String) JsonPath.read(previewResp, "$.result.content[0].text"));
        assertThat(preview.get("renderedSubject").asString()).isEqualTo("Hola Ana");
        assertThat(preview.get("unresolvedPlaceholders").get(0).asString()).isEqualTo("empresa");

        // 6. Aislamiento cruzado: key de empresa A NO puede leer plantilla de empresa B
        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc": "2.0",
                                  "id": 5,
                                  "method": "tools/call",
                                  "params": {
                                    "name": "get_email_template",
                                    "arguments": {"id": %d}
                                  }
                                }
                                """.formatted(templateBId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(org.hamcrest.Matchers.containsString("Access denied")));

        // 7. Errores JSON-RPC: metodo desconocido (-32601) y params invalidos (-32602)
        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":6,"method":"unknown/method"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32601));

        mockMvc.perform(post("/mcp")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":7,"method":"tools/call","params":{}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32602));
    }

    @Test
    @DisplayName("GET /mcp devuelve 405 y DELETE /mcp devuelve 204 en modo stateless")
    void statelessHttpVerbs() throws Exception {
        String keyResp = createMcpKey(adminAToken, "Verbs Agent A", null, List.of("READ"));
        String mcpKey = JsonPath.read(keyResp, "$.apiKey");

        mockMvc.perform(get("/mcp").header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(delete("/mcp").header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpKey))
                .andExpect(status().isNoContent());
    }

    private String createMcpKey(String bearerToken, String name, Long companyId, List<String> scopes) throws Exception {
        String scopesJson = scopes.stream().map(s -> "\"" + s + "\"").reduce((a, b) -> a + "," + b).orElse("");
        String companyField = companyId == null ? "" : "\"companyId\":" + companyId + ",";
        return mockMvc.perform(post("/api/v1/admin/mcp-keys")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {%s "name": "%s", "scopes": [%s]}
                                """.formatted(companyField, name, scopesJson)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    private String login(String email, String password) throws Exception {
        String response = mockMvc.perform(post("/api/v1/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.token");
    }

    private long createCompany(String code, String name) throws Exception {
        String response = mockMvc.perform(post("/api/v1/admin/companies")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code": "%s", "name": "%s", "active": true}
                                """.formatted(code, name)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Number id = JsonPath.read(response, "$.id");
        return id.longValue();
    }

    private void createAdmin(String email, String password, long companyId) throws Exception {
        mockMvc.perform(post("/api/v1/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "password": "%s",
                                  "role": "ADMIN",
                                  "companyId": %d,
                                  "active": true
                                }
                                """.formatted(email, password, companyId)))
                .andExpect(status().isCreated());
    }

    private long createEmailTemplate(String token, long companyId, String name, String subject, String content) throws Exception {
        String response = mockMvc.perform(post("/api/v1/admin/email-templates")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "companyId": %d,
                                  "name": "%s",
                                  "subject": "%s",
                                  "content": "%s",
                                  "contentType": "html",
                                  "active": true
                                }
                                """.formatted(companyId, name, subject, content)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Number id = JsonPath.read(response, "$.id");
        return id.longValue();
    }
}
