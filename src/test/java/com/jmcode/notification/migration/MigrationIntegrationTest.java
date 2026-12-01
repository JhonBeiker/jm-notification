package com.jmcode.notification.migration;

import com.jayway.jsonpath.JsonPath;
import com.jmcode.notification.company.repository.CompanyRepository;
import com.jmcode.notification.email.entity.EmailAccount;
import com.jmcode.notification.email.repository.EmailAccountRepository;
import com.jmcode.notification.email.repository.EmailTemplateRepository;
import com.jmcode.notification.email.service.PasswordEncryptor;
import com.jmcode.notification.telegram.entity.TelegramBotAccount;
import com.jmcode.notification.telegram.repository.TelegramBotAccountRepository;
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
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "notification.email.enabled=true",
        "notification.telegram.enabled=true",
        "notification.auth.admin-email=super@jmcode.local",
        "notification.auth.admin-password=TestPassword!2026",
        "notification.auth.jwt-secret=migration-integration-test-secret-32c",
        "notification.email.password-encryption-key=dGVzdC1rZXktMzItYnl0ZXMtZm9yLWFlcy1nY20hISE=",
        "spring.datasource.url=jdbc:h2:mem:jm-notification-migration;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class MigrationIntegrationTest {

    private static final String ADMIN_A_EMAIL = "admin-mig-a@empresa.local";
    private static final String ADMIN_A_PASSWORD = "AdminMigA!2026";

    private static boolean seeded;
    private static long companyAId;
    private static long companyBId;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CompanyRepository companyRepository;

    @Autowired
    private EmailAccountRepository emailAccountRepository;

    @Autowired
    private EmailTemplateRepository emailTemplateRepository;

    @Autowired
    private TelegramBotAccountRepository telegramBotAccountRepository;

    @Autowired
    private PasswordEncryptor passwordEncryptor;

    private String superToken;
    private String adminAToken;

    @BeforeEach
    void setUp() throws Exception {
        superToken = login("super@jmcode.local", "TestPassword!2026");
        if (!seeded) {
            companyAId = createCompany("mig-a", "Migracion A");
            companyBId = createCompany("mig-b", "Migracion B");
            createAdmin(ADMIN_A_EMAIL, ADMIN_A_PASSWORD, companyAId);
            createEmailAccount(superToken, "smtp-a", companyAId, "SmtpSecretA!1", false);
            createEmailAccount(superToken, "smtp-b", companyBId, "SmtpSecretB!2", false);
            createEmailTemplate(superToken, companyAId, "bienvenida", "Hola {{nombre}}", "<h1>Hola {{nombre}}</h1>");
            createEmailTemplate(superToken, companyBId, "factura", "Factura {{id}}", "Factura #{{id}}");
            createTelegramBot(superToken, "bot-a", companyAId, "111:TOKEN_A", "secret-a");
            createTelegramBot(superToken, "bot-b", companyBId, "222:TOKEN_B", "secret-b");
            seeded = true;
        }
        adminAToken = login(ADMIN_A_EMAIL, ADMIN_A_PASSWORD);
    }

    @Test
    @DisplayName("export sin secretos omite password SMTP y tokens de Telegram, y respeta include")
    void exportSelectiveWithoutSecrets() throws Exception {
        mockMvc.perform(get("/api/v1/admin/migration/export")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .param("include", "EMAIL_ACCOUNTS", "TELEGRAM_BOTS")
                        .param("companyId", String.valueOf(companyAId))
                        .param("download", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        containsString("attachment; filename=\"jm-notification-export-")))
                .andExpect(jsonPath("$.schemaVersion").value(1))
                .andExpect(jsonPath("$.includesSecrets").value(false))
                .andExpect(jsonPath("$.companies").value(nullValue()))
                .andExpect(jsonPath("$.emailTemplates").value(nullValue()))
                .andExpect(jsonPath("$.emailAccounts", hasSize(1)))
                .andExpect(jsonPath("$.emailAccounts[0].clientCode").value("smtp-a"))
                .andExpect(jsonPath("$.emailAccounts[0].companyCode").value("mig-a"))
                .andExpect(jsonPath("$.emailAccounts[0].password").value(nullValue()))
                .andExpect(jsonPath("$.telegramBots", hasSize(1)))
                .andExpect(jsonPath("$.telegramBots[0].clientCode").value("bot-a"))
                .andExpect(jsonPath("$.telegramBots[0].botToken").value(nullValue()))
                .andExpect(jsonPath("$.telegramBots[0].webhookSecret").value(nullValue()));
    }

    @Test
    @DisplayName("round-trip stage -> prod: exportar con secretos e importar crea empresa, cuenta, plantilla y bot")
    void roundTripExportAndImportWithSecrets() throws Exception {
        MvcResult exportResult = mockMvc.perform(get("/api/v1/admin/migration/export")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .param("companyId", String.valueOf(companyAId))
                        .param("includeSecrets", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.includesSecrets").value(true))
                .andExpect(jsonPath("$.companies[0].code").value("mig-a"))
                .andExpect(jsonPath("$.emailAccounts[0].password").value("SmtpSecretA!1"))
                .andExpect(jsonPath("$.telegramBots[0].botToken").value("111:TOKEN_A"))
                .andExpect(jsonPath("$.telegramBots[0].webhookSecret").value("secret-a"))
                .andReturn();

        // Simulamos un entorno destino distinto renombrando códigos en el JSON exportado.
        String exportJson = exportResult.getResponse().getContentAsString();
        int exportedTemplates = JsonPath.read(exportJson, "$.emailTemplates.length()");
        String prodBundle = exportJson
                .replace("\"mig-a\"", "\"prod-a\"")
                .replace("\"smtp-a\"", "\"smtp-prod-a\"")
                .replace("\"bot-a\"", "\"bot-prod-a\"");

        mockMvc.perform(post("/api/v1/admin/migration/import")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(prodBundle))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(false))
                .andExpect(jsonPath("$.conflictStrategy").value("UPSERT"))
                .andExpect(jsonPath("$.companies.created").value(1))
                .andExpect(jsonPath("$.emailAccounts.created").value(1))
                .andExpect(jsonPath("$.emailTemplates.created").value(exportedTemplates))
                .andExpect(jsonPath("$.telegramBots.created").value(1))
                .andExpect(jsonPath("$.warnings", hasSize(0)));

        EmailAccount importedAccount = emailAccountRepository.findByClientCodeIgnoreCase("smtp-prod-a").orElseThrow();
        assertThat(passwordEncryptor.isEncrypted(importedAccount.getPassword())).isTrue();
        assertThat(passwordEncryptor.decrypt(importedAccount.getPassword())).isEqualTo("SmtpSecretA!1");
        assertThat(importedAccount.getCompany().getCode()).isEqualTo("prod-a");

        TelegramBotAccount importedBot = telegramBotAccountRepository.findByClientCodeIgnoreCase("bot-prod-a").orElseThrow();
        assertThat(importedBot.getBotToken()).isEqualTo("111:TOKEN_A");
        assertThat(importedBot.getWebhookSecret()).isEqualTo("secret-a");
        assertThat(importedBot.getCompany().getCode()).isEqualTo("prod-a");
    }

    @Test
    @DisplayName("UPSERT sin secretos actualiza configuracion pero conserva password y botToken existentes")
    void upsertWithoutSecretsPreservesExistingCredentials() throws Exception {
        MvcResult exportResult = mockMvc.perform(get("/api/v1/admin/migration/export")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .param("companyId", String.valueOf(companyBId))
                        .param("include", "EMAIL_ACCOUNTS", "TELEGRAM_BOTS")
                        .param("includeSecrets", "false"))
                .andExpect(status().isOk())
                .andReturn();

        String updatedBundle = exportResult.getResponse().getContentAsString()
                .replace("smtp.example.local", "smtp-new.example.local");

        mockMvc.perform(post("/api/v1/admin/migration/import")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .param("conflictStrategy", "UPSERT")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatedBundle))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.emailAccounts.updated").value(1))
                .andExpect(jsonPath("$.telegramBots.updated").value(1))
                .andExpect(jsonPath("$.warnings", hasSize(2)));

        EmailAccount updated = emailAccountRepository.findByClientCodeIgnoreCase("smtp-b").orElseThrow();
        assertThat(updated.getHost()).isEqualTo("smtp-new.example.local");
        assertThat(passwordEncryptor.decrypt(updated.getPassword())).isEqualTo("SmtpSecretB!2");

        TelegramBotAccount bot = telegramBotAccountRepository.findByClientCodeIgnoreCase("bot-b").orElseThrow();
        assertThat(bot.getBotToken()).isEqualTo("222:TOKEN_B");
        assertThat(bot.getWebhookSecret()).isEqualTo("secret-b");
    }

    @Test
    @DisplayName("SKIP omite existentes, FAIL devuelve 409 y revierte, y dryRun no persiste cambios")
    void conflictStrategiesAndDryRun() throws Exception {
        String existingTemplateBundle = """
                {
                  "schemaVersion": 1,
                  "emailTemplates": [
                    {
                      "companyCode": "mig-a",
                      "name": "bienvenida",
                      "subject": "Cambiado",
                      "content": "<p>Nuevo</p>",
                      "contentType": "html",
                      "active": true
                    }
                  ]
                }
                """;

        // SKIP
        mockMvc.perform(post("/api/v1/admin/migration/import")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .param("conflictStrategy", "SKIP")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(existingTemplateBundle))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.emailTemplates.skipped").value(1))
                .andExpect(jsonPath("$.emailTemplates.updated").value(0));

        // FAIL -> 409
        mockMvc.perform(post("/api/v1/admin/migration/import")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .param("conflictStrategy", "FAIL")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(existingTemplateBundle))
                .andExpect(status().isConflict());

        // dryRun -> cuenta created=1 pero NO persiste en BD
        String dryRunBundle = """
                {
                  "schemaVersion": 1,
                  "companies": [
                    { "code": "dry-run-co", "name": "Dry Run Company", "active": true }
                  ]
                }
                """;

        mockMvc.perform(post("/api/v1/admin/migration/import")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .param("dryRun", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dryRunBundle))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.companies.created").value(1));

        assertThat(companyRepository.existsByCodeIgnoreCase("dry-run-co")).isFalse();
    }

    @Test
    @DisplayName("ADMIN exporta e importa solo su empresa y se bloquea en empresas o datos ajenos")
    void adminScopedExportAndImport() throws Exception {
        // Export sin include: trae solo los datos de mig-a y companies=null
        mockMvc.perform(get("/api/v1/admin/migration/export")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companies").value(nullValue()))
                .andExpect(jsonPath("$.emailAccounts", hasSize(1)))
                .andExpect(jsonPath("$.emailAccounts[0].clientCode").value("smtp-a"))
                .andExpect(jsonPath("$.emailTemplates[0].name").value("bienvenida"))
                .andExpect(jsonPath("$.telegramBots[0].clientCode").value("bot-a"));

        // Export COMPANIES -> 403
        mockMvc.perform(get("/api/v1/admin/migration/export")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .param("include", "COMPANIES"))
                .andExpect(status().isForbidden());

        // Export otra empresa -> 403
        mockMvc.perform(get("/api/v1/admin/migration/export")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .param("companyId", String.valueOf(companyBId)))
                .andExpect(status().isForbidden());

        // Import COMPANIES -> 403
        mockMvc.perform(post("/api/v1/admin/migration/import")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"schemaVersion\":1,\"companies\":[{\"code\":\"otra\",\"name\":\"Otra\"}]}"))
                .andExpect(status().isForbidden());

        // Import plantilla de otra empresa -> 403
        mockMvc.perform(post("/api/v1/admin/migration/import")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "schemaVersion": 1,
                                  "emailTemplates": [
                                    {"companyCode": "mig-b", "name": "hack", "subject": "X", "content": "Y"}
                                  ]
                                }
                                """))
                .andExpect(status().isForbidden());

        // Import plantilla propia -> 200 OK
        mockMvc.perform(post("/api/v1/admin/migration/import")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "schemaVersion": 1,
                                  "emailTemplates": [
                                    {"name": "tpl-admin-a", "subject": "Aviso", "content": "<b>Hola</b>"}
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.emailTemplates.created").value(1));

        assertThat(emailTemplateRepository.existsByCompanyIdAndNameIgnoreCase(companyAId, "tpl-admin-a")).isTrue();
    }

    @Test
    @DisplayName("validaciones: schemaVersion invalido, alta sin password y sin autenticacion")
    void validationAndAuthErrors() throws Exception {
        mockMvc.perform(get("/api/v1/admin/migration/export"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/admin/migration/import")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"schemaVersion\":99}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/admin/migration/import")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "schemaVersion": 1,
                                  "emailAccounts": [
                                    {
                                      "companyCode": "mig-a",
                                      "clientCode": "smtp-no-pass",
                                      "host": "smtp.example.local",
                                      "port": 587,
                                      "username": "user@example.local"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isBadRequest());
    }

    private String login(String email, String password) throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private long createCompany(String code, String name) throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/companies")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"name\":\"" + name + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private void createAdmin(String email, String password, long companyId) throws Exception {
        mockMvc.perform(post("/api/v1/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","name":"Admin","password":"%s","role":"ADMIN","companyId":%d,"active":true}
                                """.formatted(email, password, companyId)))
                .andExpect(status().isCreated());
    }

    private void createEmailAccount(String token, String clientCode, long companyId, String password, boolean isDefault)
            throws Exception {
        mockMvc.perform(post("/api/v1/admin/email-accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "companyId": %d,
                                  "clientCode": "%s",
                                  "name": "Cuenta %s",
                                  "host": "smtp.example.local",
                                  "port": 587,
                                  "username": "%s@example.local",
                                  "password": "%s",
                                  "fromAddress": "%s@example.local",
                                  "protocol": "smtp",
                                  "auth": true,
                                  "starttlsEnable": true,
                                  "starttlsRequired": false,
                                  "sslEnable": false,
                                  "active": true,
                                  "isDefault": %s,
                                  "connectionTimeoutMs": 5000,
                                  "timeoutMs": 5000,
                                  "writeTimeoutMs": 5000
                                }
                                """.formatted(companyId, clientCode, clientCode, clientCode, password, clientCode, isDefault)))
                .andExpect(status().isCreated());
    }

    private void createEmailTemplate(String token, long companyId, String name, String subject, String content)
            throws Exception {
        mockMvc.perform(post("/api/v1/admin/email-templates")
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
                .andExpect(status().isCreated());
    }

    private void createTelegramBot(String token, String clientCode, long companyId, String botToken, String webhookSecret)
            throws Exception {
        mockMvc.perform(post("/api/v1/admin/telegram-bot-accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "companyId": %d,
                                  "clientCode": "%s",
                                  "name": "Bot %s",
                                  "botToken": "%s",
                                  "apiUrl": "https://api.telegram.org",
                                  "webhookSecret": "%s",
                                  "webhookAutoRegister": false,
                                  "requireActiveSubscriber": true,
                                  "active": true,
                                  "isDefault": false
                                }
                                """.formatted(companyId, clientCode, clientCode, botToken, webhookSecret)))
                .andExpect(status().isCreated());
    }
}
