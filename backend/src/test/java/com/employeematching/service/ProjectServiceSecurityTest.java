package com.employeematching.service;

import com.employeematching.dto.request.ProjectRequest;
import com.employeematching.entity.Manager;
import com.employeematching.entity.MatchResult;
import com.employeematching.entity.Project;
import com.employeematching.entity.User;
import com.employeematching.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ProjectServiceSecurityTest {

    private final ProjectRepository projectRepository = mock(ProjectRepository.class);
    private final ManagerRepository managerRepository = mock(ManagerRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final ProjectSkillRepository projectSkillRepository = mock(ProjectSkillRepository.class);
    private final ProjectAssignmentRepository projectAssignmentRepository = mock(ProjectAssignmentRepository.class);
    private final SkillRepository skillRepository = mock(SkillRepository.class);

    private final MatchResultRepository matchResultRepository = mock(MatchResultRepository.class);

    private ProjectService service;
    private User employeeUser;
    private User ownerUser;
    private User otherManagerUser;
    private Project project;

    @BeforeEach
    void setUp() {
        service = new ProjectService(projectRepository, managerRepository, userRepository,
                projectSkillRepository, projectAssignmentRepository, skillRepository,
                matchResultRepository);

        employeeUser = user(1L, "emp@test.com", User.Role.EMPLOYEE);
        ownerUser = user(2L, "owner@test.com", User.Role.MANAGER);
        otherManagerUser = user(3L, "other@test.com", User.Role.MANAGER);

        Manager owner = new Manager();
        owner.setId(20L);
        owner.setUser(ownerUser);
        project = new Project();
        project.setId(100L);
        project.setManager(owner);
        when(projectRepository.findById(100L)).thenReturn(Optional.of(project));
        when(projectAssignmentRepository.findByProjectId(100L)).thenReturn(List.of());
        when(projectSkillRepository.findByProjectId(100L)).thenReturn(List.of());
    }

    private User user(Long id, String email, User.Role role) {
        User u = new User();
        u.setId(id);
        u.setEmail(email);
        u.setRole(role);
        u.setActive(true);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(u));
        return u;
    }

    private Authentication auth(User u) {
        return new UsernamePasswordAuthenticationToken(u.getEmail(), null, List.of());
    }

    @Test
    void employeeCannotCreateProjectOrGetAManagerProfile() {
        ProjectRequest request = new ProjectRequest();
        request.setTitle("t");
        request.setDescription("d");

        assertThatThrownBy(() -> service.createProject(request, auth(employeeUser)))
                .hasMessageContaining("not authorized");
        assertThatThrownBy(() -> service.getMyProjects(auth(employeeUser)))
                .hasMessageContaining("not authorized");

        verify(managerRepository, never()).save(any());
        verify(projectRepository, never()).save(any());
    }

    @Test
    void onlyOwnerCanReadProject() {
        assertThatNoException().isThrownBy(() -> service.getProjectById(100L, auth(ownerUser)));
        assertThatThrownBy(() -> service.getProjectById(100L, auth(otherManagerUser)))
                .hasMessageContaining("not authorized");
        assertThatThrownBy(() -> service.getProjectById(100L, auth(employeeUser)))
                .hasMessageContaining("not authorized");
    }

    @Test
    void deletingAProjectRemovesItsMatchResultsFirst() {
        MatchResult result = new MatchResult();
        when(matchResultRepository.findByProjectId(100L)).thenReturn(List.of(result));

        service.deleteProject(100L, auth(ownerUser));

        var order = inOrder(matchResultRepository, projectRepository);
        order.verify(matchResultRepository).deleteAll(List.of(result));
        order.verify(projectRepository).delete(project);
    }
}
