package com.jmcode.notification.security;

import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.company.service.CompanyService;
import com.jmcode.notification.security.entity.AdminUser;
import com.jmcode.notification.security.model.Role;
import com.jmcode.notification.security.service.AdminUserService;
import com.jmcode.notification.security.service.JwtService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "notification.email.enabled=false",
        "notification.telegram.enabled=false",
        "notification.whatsapp.enabled=false",
        "notification.queue.worker-enabled=false",
        "notification.auth.admin-email=super@jmcode.local",
        "notification.auth.admin-password=TestPassword!2026",
        "notification.auth.jwt-secret=jwt-cors-integration-secret-32-ch",
        "notification.email.password-encryption-key=dGVzdC1rZXktMzItYnl0ZXMtZm9yLWFlcy1nY20hISE=",
        "notification.cors.allowed-origins=https://admin.jmcode.dev,https://panel.jmcode.dev",
        "spring.datasource.url=jdbc:h2:mem:jm-notification-jwt-cors;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class JwtAndCorsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CompanyService companyService;

    @Autowired
    private AdminUserService adminUserService;

    @Autowired
    private JwtService jwtService;

    @Test
    @DisplayName("desactivar un admin invalida inmediatamente su JWT existente")
    void deactivatingAdminInvalidatesExistingJwtImmediately() throws Exception {
        Company company = createCompany("jwt-user-co");
        AdminUser admin = adminUserService.create("user-deact@jmcode.local", "Pass!1234", Role.ADMIN, company);
        String token = jwtService.issue(admin.getId(), admin.getEmail(), Role.ADMIN, company.getId());

        mockMvc.perform(get("/api/v1/admin/email-accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());

        adminUserService.update(admin.getId(), Role.ADMIN, company, false);

        mockMvc.perform(get("/api/v1/admin/email-accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("desactivar una empresa invalida inmediatamente el JWT de sus admins")
    void deactivatingCompanyInvalidatesExistingJwtImmediately() throws Exception {
        Company company = createCompany("jwt-comp-co");
        AdminUser admin = adminUserService.create("comp-deact@jmcode.local", "Pass!1234", Role.ADMIN, company);
        String token = jwtService.issue(admin.getId(), admin.getEmail(), Role.ADMIN, company.getId());

        mockMvc.perform(get("/api/v1/admin/email-accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());

        company.setActive(false);
        companyService.save(company);

        mockMvc.perform(get("/api/v1/admin/email-accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("CORS permite orígenes configurados en notification.cors.allowed-origins y rechaza otros")
    void corsAllowsConfiguredOriginAndRejectsUnknownOrigin() throws Exception {
        mockMvc.perform(options("/api/v1/admin/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://admin.jmcode.dev")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Content-Type,Authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://admin.jmcode.dev"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));

        mockMvc.perform(options("/api/v1/admin/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    private Company createCompany(String code) {
        Company company = new Company();
        company.setCode(code);
        company.setName("Company " + code);
        company.setActive(true);
        return companyService.save(company);
    }
}
