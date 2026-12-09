package com.employeematching.service;

import com.employeematching.dto.response.JdExtractionPreviewDTO;
import com.employeematching.dto.response.ResumeExtractionPreviewDTO;
import com.employeematching.entity.*;
import com.employeematching.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AssistiveDocumentServiceTest {

    private final SkillRepository skillRepository = mock(SkillRepository.class);
    private final SkillAliasRepository skillAliasRepository = mock(SkillAliasRepository.class);
    private final EmployeeRepository employeeRepository = mock(EmployeeRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final EmployeeSkillRepository employeeSkillRepository = mock(EmployeeSkillRepository.class);
    private final EducationRepository educationRepository = mock(EducationRepository.class);
    private final CertificationRepository certificationRepository = mock(CertificationRepository.class);
    private final ExperienceRepository experienceRepository = mock(ExperienceRepository.class);

    private AssistiveDocumentService service;

    @BeforeEach
    void setUp() {
        service = new AssistiveDocumentService(skillRepository, skillAliasRepository, employeeRepository,
                userRepository, employeeSkillRepository, educationRepository, certificationRepository,
                experienceRepository, mock(ProjectRepository.class), mock(ProjectSkillRepository.class));

        List<Skill> skills = new ArrayList<>();
        long id = 1;
        for (String name : List.of("Java", "JavaScript", "C++", "C#", "Go", "Express", "Docker", "Spring Boot", "REST APIs", "Node.js", "Kubernetes")) {
            Skill s = new Skill(name, "x");
            s.setId(id++);
            skills.add(s);
        }
        when(skillRepository.findAll()).thenReturn(skills);
        Skill k8s = skills.stream().filter(s -> s.getName().equals("Kubernetes")).findFirst().orElseThrow();
        Skill rest = skills.stream().filter(s -> s.getName().equals("REST APIs")).findFirst().orElseThrow();
        when(skillAliasRepository.findAll()).thenReturn(List.of(new SkillAlias("K8s", k8s), new SkillAlias("REST", rest)));
    }

    private List<String> skillNames(ResumeExtractionPreviewDTO p) {
        return p.getSkills().stream().map(ResumeExtractionPreviewDTO.ExtractedSkill::getSkillName).toList();
    }

    @Test
    void detectsSymbolSkillsAndIgnoresEnglishWords() {
        String text = """
                Priya Sharma
                Skills: C++, C#, Java, K8s, Docker
                I like to go hiking and express ideas clearly. Rest days matter.
                """;
        List<String> names = skillNames(service.parseResumeFromText(text));

        assertThat(names).contains("C++", "C#", "Java", "Kubernetes", "Docker");
        assertThat(names).doesNotContain("Go", "Express", "REST APIs", "JavaScript");
    }

    @Test
    void resumeExperienceAndEducationComeFromTheDocument() {
        String text = """
                Priya Sharma
                Backend Developer
                EXPERIENCE
                Acme Payments | Backend Developer | Jan 2019 - Present
                Built Java services.
                Globex Corp
                Software Engineer, 2016 - 2018
                EDUCATION
                B.Tech in Computer Engineering, 2016
                National Institute of Technology, Trichy
                """;
        ResumeExtractionPreviewDTO p = service.parseResumeFromText(text);

        assertThat(p.getExperience()).hasSize(2);
        var first = p.getExperience().get(0);
        assertThat(first.getCompany()).isEqualTo("Acme Payments");
        assertThat(first.getRoleTitle()).isEqualTo("Backend Developer");
        assertThat(first.getStartDate()).isEqualTo("2019");
        assertThat(first.isCurrent()).isTrue();
        var second = p.getExperience().get(1);
        assertThat(second.getCompany()).isEqualTo("Globex Corp");
        assertThat(second.getRoleTitle()).isEqualTo("Software Engineer");
        assertThat(second.getEndDate()).isEqualTo("2018");

        // Nothing invented
        assertThat(p.getExperience()).allSatisfy(e -> {
            assertThat(e.getCompany()).isNotEqualTo("Technology Solutions Inc.");
            assertThat(e.getTechnologiesUsed()).isNull();
            assertThat(e.getDomain()).isNull();
        });

        assertThat(p.getEducation()).hasSize(1);
        assertThat(p.getEducation().get(0).getFieldOfStudy()).isEqualTo("Computer Engineering");
        assertThat(p.getEducation().get(0).getInstitution()).isEqualTo("National Institute of Technology, Trichy");
    }

    @Test
    void stackedLayoutKeepsEachValueOnItsOwnLine() {
        String text = """
                Priya Sharma
                EXPERIENCE
                Backend Developer
                Acme Payments Ltd
                Jan 2020 - Present
                Built payment services in Java.
                Globex Corp
                Software Engineer
                2016 - 2019
                EDUCATION
                Bachelor of Technology in Computer Science
                Example Institute of Technology
                2019
                """;
        ResumeExtractionPreviewDTO p = service.parseResumeFromText(text);

        assertThat(p.getExperience()).hasSize(2);
        assertThat(p.getExperience().get(0).getRoleTitle()).isEqualTo("Backend Developer");
        assertThat(p.getExperience().get(0).getCompany()).isEqualTo("Acme Payments Ltd");
        assertThat(p.getExperience().get(1).getRoleTitle()).isEqualTo("Software Engineer");
        assertThat(p.getExperience().get(1).getCompany()).isEqualTo("Globex Corp");

        assertThat(p.getEducation()).hasSize(1);
        var edu = p.getEducation().get(0);
        assertThat(edu.getFieldOfStudy()).isEqualTo("Computer Science");
        assertThat(edu.getInstitution()).isEqualTo("Example Institute of Technology");
        assertThat(edu.getGraduationYear()).isEqualTo(2019);
    }

    @Test
    void previewSurvivesJsonRoundTripSoItCanBeApplied() {
        ResumeExtractionPreviewDTO p = service.parseResumeFromText("""
                Priya Sharma
                Backend Developer
                Skills: Java, Docker
                Acme Payments | Backend Developer | Jan 2019 - Present
                B.Tech in Computer Engineering, 2016
                AWS Certified Developer
                """);
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        String json = mapper.writeValueAsString(p);

        ResumeExtractionPreviewDTO back = mapper.readValue(json, ResumeExtractionPreviewDTO.class);

        assertThat(back.getExperience()).hasSize(1);
        assertThat(back.getExperience().get(0).isCurrent()).isTrue();
        assertThat(back.getSkills()).hasSize(2);
    }

    @Test
    void jdPreviewSurvivesJsonRoundTripSoItCanBeApplied() {
        JdExtractionPreviewDTO p = service.parseJdFromText("""
                Backend Developer
                Required: Java, Docker
                Kubernetes is a plus
                """);
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();

        JdExtractionPreviewDTO back = mapper.readValue(mapper.writeValueAsString(p), JdExtractionPreviewDTO.class);

        assertThat(back.getSkills()).extracting(JdExtractionPreviewDTO.ExtractedJdSkill::isMandatory)
                .containsExactlyElementsOf(p.getSkills().stream().map(JdExtractionPreviewDTO.ExtractedJdSkill::isMandatory).toList());
        assertThat(back.getSkills()).anyMatch(JdExtractionPreviewDTO.ExtractedJdSkill::isMandatory);
    }

    @Test
    void unknownEducationFieldsStayEmpty() {
        ResumeExtractionPreviewDTO p = service.parseResumeFromText("Some Person\nMBA\n");
        assertThat(p.getEducation()).hasSize(1);
        assertThat(p.getEducation().get(0).getFieldOfStudy()).isNull();
        assertThat(p.getEducation().get(0).getInstitution()).isNull();
    }

    @Test
    void jdMarksOnlyRequiredSkillsMandatoryAndInventsNothing() {
        String jd = """
                We are hiring for a new platform team.
                Required skills:
                - Java
                - Spring Boot
                Nice to have:
                - Docker
                Experience with Kubernetes is a plus.
                """;
        JdExtractionPreviewDTO p = service.parseJdFromText(jd);
        Map<String, Boolean> mandatory = new HashMap<>();
        p.getSkills().forEach(s -> mandatory.put(s.getSkillName(), s.isMandatory()));

        assertThat(mandatory).containsEntry("Java", true)
                .containsEntry("Spring Boot", true)
                .containsEntry("Docker", false)
                .containsEntry("Kubernetes", false);

        assertThat(p.getRequiredRole()).isNull();
        assertThat(p.getRequiredDomain()).isNull();
        assertThat(p.getMinExperienceYears()).isNull();
        assertThat(p.getRequiredDegreeField()).isNull();
        // The title is the document's first line, not a made-up "Engineering Project".
        assertThat(p.getTitle()).isEqualTo("We are hiring for a new platform team.");
    }

    @Test
    void jdTitleIsTheFirstLineAndNeverInvented() {
        assertThat(service.parseJdFromText("\n\nSenior Backend Developer - Payments\nJava required").getTitle())
                .isEqualTo("Senior Backend Developer - Payments");
        assertThat(service.parseJdFromText("   \n").getTitle()).isNull();
    }

    @Test
    void jdReadsStatedRequirements() {
        JdExtractionPreviewDTO p = service.parseJdFromText(
                "Backend Developer\nMust have 4+ years of experience with Java.\nBachelor's degree in Computer Science.");
        assertThat(p.getRequiredRole()).isEqualTo("Backend Developer");
        assertThat(p.getMinExperienceYears()).isEqualTo(4.0);
        assertThat(p.getRequiredDegreeLevel()).isEqualTo("BACHELOR");
        assertThat(p.getRequiredDegreeField()).isEqualTo("Computer Science");
        assertThat(p.getSkills()).anySatisfy(s -> {
            assertThat(s.getSkillName()).isEqualTo("Java");
            assertThat(s.isMandatory()).isTrue();
        });
    }

    @Test
    void applyingTheSameResumeTwiceDoesNotDuplicateRecords() {
        User user = new User();
        user.setId(1L);
        user.setEmail("emp@test.com");
        user.setRole(User.Role.EMPLOYEE);
        Employee employee = new Employee();
        employee.setId(10L);
        employee.setUser(user);
        when(userRepository.findByEmail("emp@test.com")).thenReturn(Optional.of(user));
        when(employeeRepository.findByUserId(1L)).thenReturn(Optional.of(employee));

        Education savedEdu = new Education();
        savedEdu.setDegree("B.Tech");
        savedEdu.setInstitution("Not specified");
        savedEdu.setGraduationYear(2016);
        Certification savedCert = new Certification();
        savedCert.setName("CKA");
        Experience savedExp = new Experience();
        savedExp.setCompany("Acme");
        savedExp.setStartDate("2019");
        savedExp.setRoleTitle("Not specified");
        when(educationRepository.findByEmployeeId(10L)).thenReturn(List.of(savedEdu));
        when(certificationRepository.findByEmployeeId(10L)).thenReturn(List.of(savedCert));
        when(experienceRepository.findByEmployeeId(10L)).thenReturn(List.of(savedExp));

        ResumeExtractionPreviewDTO dto = new ResumeExtractionPreviewDTO();
        dto.setEducation(List.of(new ResumeExtractionPreviewDTO.ExtractedEducation(
                "B.Tech", "BACHELOR", null, null, 2016, "MEDIUM")));
        dto.setCertifications(List.of(new ResumeExtractionPreviewDTO.ExtractedCertification("cka", null, "HIGH")));
        dto.setExperience(List.of(new ResumeExtractionPreviewDTO.ExtractedExperience(
                "Acme", null, "2019", null, true, null, null, null, "LOW")));

        service.applyVerifiedResume(dto, new UsernamePasswordAuthenticationToken("emp@test.com", null, List.of()));

        verify(educationRepository, never()).save(any());
        verify(certificationRepository, never()).save(any());
        verify(experienceRepository, never()).save(any());
    }
}
