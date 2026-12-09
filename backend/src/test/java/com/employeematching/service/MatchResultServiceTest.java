package com.employeematching.service;

import com.employeematching.dto.response.MatchResultResponse;
import com.employeematching.entity.*;
import com.employeematching.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MatchResultServiceTest {

    private final MatchResultRepository matchResultRepository = mock(MatchResultRepository.class);
    private final EmployeeRepository employeeRepository = mock(EmployeeRepository.class);
    private final ProjectRepository projectRepository = mock(ProjectRepository.class);
    private final EmployeeSkillRepository employeeSkillRepository = mock(EmployeeSkillRepository.class);
    private final ProjectSkillRepository projectSkillRepository = mock(ProjectSkillRepository.class);
    private final CertificationRepository certificationRepository = mock(CertificationRepository.class);
    private final EducationRepository educationRepository = mock(EducationRepository.class);
    private final ExperienceRepository experienceRepository = mock(ExperienceRepository.class);
    private final SkillAliasRepository skillAliasRepository = mock(SkillAliasRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);

    private MatchResultService service;
    private User managerUser;
    private Project project;
    private long nextId = 1;

    @BeforeEach
    void setUp() {
        service = new MatchResultService(matchResultRepository, employeeRepository, projectRepository,
                employeeSkillRepository, projectSkillRepository, certificationRepository, educationRepository,
                experienceRepository, skillAliasRepository, userRepository);

        when(matchResultRepository.findByEmployeeIdAndProjectId(anyLong(), anyLong())).thenReturn(Optional.empty());
        when(matchResultRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        managerUser = user("mgr@test.com", User.Role.MANAGER, true);
        Manager manager = new Manager();
        manager.setId(nextId++);
        manager.setUser(managerUser);
        project = new Project();
        project.setId(nextId++);
        project.setTitle("Platform");
        project.setManager(manager);
        when(projectRepository.findById(project.getId())).thenReturn(Optional.of(project));
    }

    private User user(String email, User.Role role, boolean active) {
        User u = new User();
        u.setId(nextId++);
        u.setEmail(email);
        u.setRole(role);
        u.setActive(active);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(u));
        return u;
    }

    private Employee employee(String email, boolean active) {
        Employee e = new Employee();
        e.setId(nextId++);
        e.setUser(user(email, User.Role.EMPLOYEE, active));
        return e;
    }

    @Test
    void projectWithNoRequirementsGivesFullMarksWhereNothingIsAsked() {
        MatchResultResponse r = service.performMatchCalculation(employee("a@test.com", true), project);

        assertThat(r.getSkillsPoints()).isEqualTo(35.0);
        assertThat(r.getExperiencePoints()).isEqualTo(20.0);
        assertThat(r.getRolePoints()).isEqualTo(15.0);
        assertThat(r.getEducationPoints()).isEqualTo(12.0);
        assertThat(r.getDomainPoints()).isEqualTo(8.0);
        assertThat(r.isMandatoryPassed()).isTrue();
    }

    @Test
    void myMatchesAreRecalculatedInsteadOfReadFromStaleRows() {
        Employee me = employee("me@test.com", true);
        when(employeeRepository.findByUserId(me.getUser().getId())).thenReturn(Optional.of(me));
        project.setStatus("OPEN");
        when(projectRepository.findByStatus("OPEN")).thenReturn(List.of(project));

        Project closed = new Project();
        closed.setId(nextId++);
        closed.setTitle("Old project");
        closed.setStatus("CLOSED");

        MatchResult staleOpen = new MatchResult();
        staleOpen.setEmployee(me);
        staleOpen.setProject(project);
        staleOpen.setMatchScore(10.0);
        MatchResult staleClosed = new MatchResult();
        staleClosed.setEmployee(me);
        staleClosed.setProject(closed);
        staleClosed.setMatchScore(10.0);
        when(matchResultRepository.findByEmployeeId(me.getId())).thenReturn(List.of(staleOpen, staleClosed));

        List<MatchResultResponse> results = service.getMyMatchResults(new UsernamePasswordAuthenticationToken("me@test.com", null));

        assertThat(results).hasSize(2);
        assertThat(results).allSatisfy(r -> assertThat(r.getMatchScore()).isGreaterThan(10.0));
    }

    @Test
    void oldGeneralDomainPlaceholderIsNotARequirement() {
        project.setRequiredDomain("General");
        project.setDomainMandatory(true);

        MatchResultResponse r = service.performMatchCalculation(employee("a@test.com", true), project);

        assertThat(r.getDomainPoints()).isEqualTo(8.0);
        assertThat(r.isMandatoryPassed()).isTrue();
    }

    @Test
    void mandatoryEducationWithoutADegreeLevelDoesNotFailCandidates() {
        project.setEducationMandatory(true); // flag set, but no degree chosen

        MatchResultResponse r = service.performMatchCalculation(employee("a@test.com", true), project);

        assertThat(r.isMandatoryPassed()).isTrue();
        assertThat(r.getMatchScore()).isGreaterThan(40.0);
    }

    @Test
    void displayedPointsEqualEarnedPoints() {
        project.setMinExperienceYears(4.0);
        Employee e = employee("a@test.com", true);
        e.setTotalExperienceYears(3); // 3/4 * 14 = 10.5 base + 6 bonus = 16.5

        MatchResultResponse r = service.performMatchCalculation(e, project);

        assertThat(r.getExperiencePoints()).isEqualTo(16.5);
    }

    @Test
    void deactivatedEmployeesAreNotRanked() {
        Employee active = employee("active@test.com", true);
        Employee gone = employee("gone@test.com", false);
        when(employeeRepository.findAll()).thenReturn(List.of(active, gone));

        List<MatchResultResponse> ranked = service.calculateAllMatchesForProject(project.getId(),
                new UsernamePasswordAuthenticationToken("mgr@test.com", null, List.of()));

        assertThat(ranked).extracting(MatchResultResponse::getEmployeeEmail).containsExactly("active@test.com");
        verify(skillAliasRepository, times(1)).findAll(); // aliases loaded once per run, not per employee/skill
    }
}
