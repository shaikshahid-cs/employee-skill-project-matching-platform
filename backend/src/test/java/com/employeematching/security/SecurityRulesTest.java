package com.employeematching.security;

import com.employeematching.config.SecurityConfig;
import com.employeematching.entity.User;
import com.employeematching.exception.ApiException;
import com.employeematching.repository.UserRepository;
import com.employeematching.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Runs every controller behind the real security filter chain and JWT filter,
 * with the services mocked, to check which role can reach which route.
 */
@WebMvcTest(properties = "jwt.secret=test-secret-key-that-is-at-least-32-bytes-long")
@Import({SecurityConfig.class, JwtService.class})
class SecurityRulesTest {

    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;

    @MockitoBean UserRepository userRepository;

    @MockitoBean AdminService adminService;
    @MockitoBean AssistiveDocumentService assistiveDocumentService;
    @MockitoBean AuthService authService;
    @MockitoBean CertificationService certificationService;
    @MockitoBean EducationService educationService;
    @MockitoBean EmployeeService employeeService;
    @MockitoBean EmployeeSkillService employeeSkillService;
    @MockitoBean ExperienceService experienceService;
    @MockitoBean ManagerService managerService;
    @MockitoBean MatchResultService matchResultService;
    @MockitoBean ProjectAssignmentService projectAssignmentService;
    @MockitoBean ProjectService projectService;
    @MockitoBean ProjectSkillService projectSkillService;
    @MockitoBean SkillService skillService;

    private static final String PROJECT_JSON = "{\"title\":\"t\",\"description\":\"d\"}";

    private String employee;
    private String manager;
    private String admin;

    @BeforeEach
    void setUp() {
        employee = tokenFor("emp@test.com", User.Role.EMPLOYEE, true);
        manager = tokenFor("mgr@test.com", User.Role.MANAGER, true);
        admin = tokenFor("admin@test.com", User.Role.ADMIN, true);
    }

    private String tokenFor(String email, User.Role role, boolean active) {
        User user = new User();
        user.setId((long) email.hashCode());
        user.setEmail(email);
        user.setRole(role);
        user.setActive(active);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
        return jwtService.generateToken(email, user.getId(), role.name());
    }

    private void expect(AbstractMockHttpServletRequestBuilder<?> request, String token, ResultMatcher result) throws Exception {
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        mvc.perform(request).andExpect(result);
    }

    // ---- The privilege escalation: employees reaching manager routes via plural aliases ----

    @Test
    void employeeCannotUseManagerAliasRoutes() throws Exception {
        expect(post("/api/managers/projects").contentType(MediaType.APPLICATION_JSON).content(PROJECT_JSON),
                employee, status().isForbidden());
        expect(get("/api/managers/projects"), employee, status().isForbidden());
        expect(get("/api/managers/projects/1/candidates"), employee, status().isForbidden());
        expect(get("/api/managers/profile"), employee, status().isForbidden());
        expect(get("/api/managers/project-skills/project/1"), employee, status().isForbidden());
    }

    @Test
    void employeeCannotUseManagerRoutes() throws Exception {
        expect(post("/api/manager/projects").contentType(MediaType.APPLICATION_JSON).content(PROJECT_JSON),
                employee, status().isForbidden());
        expect(get("/api/manager/projects/1"), employee, status().isForbidden());
        expect(post("/api/manager/jd/projects/1/apply").contentType(MediaType.APPLICATION_JSON).content("{}"),
                employee, status().isForbidden());
    }

    @Test
    void managerCannotUseEmployeeAliasRoutes() throws Exception {
        expect(get("/api/employees/profile"), manager, status().isForbidden());
        expect(get("/api/employees/skills"), manager, status().isForbidden());
        expect(get("/api/employees/education"), manager, status().isForbidden());
        expect(get("/api/certifications"), manager, status().isForbidden());
        expect(get("/api/projects/recommendations"), manager, status().isForbidden());
    }

    @Test
    void nonAdminsCannotUseAdminRoutes() throws Exception {
        expect(get("/api/admin/users"), employee, status().isForbidden());
        expect(get("/api/admin/users"), manager, status().isForbidden());
    }

    @Test
    void onlyManagersAndAdminsCanCreateCatalogSkills() throws Exception {
        String body = "{\"name\":\"Rust\"}";
        expect(post("/api/skills").contentType(MediaType.APPLICATION_JSON).content(body),
                employee, status().isForbidden());
        expect(post("/api/skills").contentType(MediaType.APPLICATION_JSON).content(body),
                manager, status().isCreated());
        expect(post("/api/skills").contentType(MediaType.APPLICATION_JSON).content(body),
                admin, status().isCreated());
        expect(get("/api/skills"), employee, status().isOk());
    }

    // ---- The frontend's routes still work for the right role ----

    @Test
    void rightfulRolesStillReachTheirRoutes() throws Exception {
        expect(get("/api/managers/projects"), manager, status().isOk());
        expect(get("/api/managers/profile"), manager, status().isOk());
        expect(get("/api/managers/project-skills/project/1"), manager, status().isOk());
        expect(get("/api/certifications"), employee, status().isOk());
        expect(get("/api/employee/profile"), employee, status().isOk());
        expect(get("/api/projects/recommendations"), employee, status().isOk());
        expect(get("/api/projects/open"), employee, status().isOk());
        expect(get("/api/admin/users"), admin, status().isOk());
        expect(get("/api/match-results/my-matches"), employee, status().isOk());
    }

    // ---- Authentication failures return 401 so the frontend logs out ----

    @Test
    void missingOrBadTokenGets401() throws Exception {
        expect(get("/api/managers/projects"), null, status().isUnauthorized());
        expect(get("/api/auth/me"), null, status().isUnauthorized());
        expect(get("/api/managers/projects"), "not-a-jwt", status().isUnauthorized());
    }

    @Test
    void deactivatedUserGets401() throws Exception {
        String token = tokenFor("gone@test.com", User.Role.MANAGER, false);
        expect(get("/api/managers/projects"), token, status().isUnauthorized());
    }

    @Test
    void roleComesFromDatabaseNotToken() throws Exception {
        // Token says MANAGER, but the account is now an EMPLOYEE.
        tokenFor("demoted@test.com", User.Role.EMPLOYEE, true);
        String staleToken = jwtService.generateToken("demoted@test.com", 99L, "MANAGER");
        expect(get("/api/managers/projects"), staleToken, status().isForbidden());
    }

    @Test
    void loginAndLogoutArePublic() throws Exception {
        expect(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"a@b.com\",\"password\":\"x\"}"), null, status().isOk());
        expect(post("/api/auth/logout"), null, status().isOk());
    }

    // ---- Errors keep their real status instead of a generic 500 ----

    @Test
    void wrongCurrentPasswordIs400() throws Exception {
        doThrow(ApiException.badRequest("Current password is incorrect"))
                .when(authService).changePassword(any(), any());
        expect(post("/api/auth/change-password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"wrong1\",\"newPassword\":\"newpass1\"}"),
                employee, status().isBadRequest());
    }

    @Test
    void deactivatedLoginIs403() throws Exception {
        when(authService.login(any())).thenThrow(ApiException.forbidden("Your account is currently deactivated."));
        expect(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"a@b.com\",\"password\":\"x\"}"), null, status().isForbidden());
    }

    @Test
    void unknownUrlIs404AndMissingUploadIs400() throws Exception {
        expect(get("/api/manager/does-not-exist"), manager, status().isNotFound());
        expect(multipart("/api/employee/resume/extract"), employee, status().isBadRequest());
    }

    @Test
    void duplicateDataIs409() throws Exception {
        when(adminService.createEmployee(any()))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("dup"));
        expect(post("/api/admin/employees").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"x@y.com\",\"fullName\":\"X\"}"), admin, status().isConflict());
    }
}
