package com.employeematching.service;

import com.employeematching.exception.ApiException;
import com.employeematching.dto.response.JdExtractionPreviewDTO;
import com.employeematching.dto.response.ResumeExtractionPreviewDTO;
import com.employeematching.dto.response.ResumeExtractionPreviewDTO.*;
import com.employeematching.dto.response.JdExtractionPreviewDTO.ExtractedJdSkill;
import com.employeematching.entity.*;
import com.employeematching.repository.*;
import org.apache.tika.Tika;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class AssistiveDocumentService {

    private final Tika tika = new Tika();
    private final SkillRepository skillRepository;
    private final SkillAliasRepository skillAliasRepository;
    private final EmployeeRepository employeeRepository;
    private final UserRepository userRepository;
    private final EmployeeSkillRepository employeeSkillRepository;
    private final EducationRepository educationRepository;
    private final CertificationRepository certificationRepository;
    private final ExperienceRepository experienceRepository;
    private final ProjectRepository projectRepository;
    private final ProjectSkillRepository projectSkillRepository;

    public AssistiveDocumentService(
            SkillRepository skillRepository,
            SkillAliasRepository skillAliasRepository,
            EmployeeRepository employeeRepository,
            UserRepository userRepository,
            EmployeeSkillRepository employeeSkillRepository,
            EducationRepository educationRepository,
            CertificationRepository certificationRepository,
            ExperienceRepository experienceRepository,
            ProjectRepository projectRepository,
            ProjectSkillRepository projectSkillRepository) {
        this.skillRepository = skillRepository;
        this.skillAliasRepository = skillAliasRepository;
        this.employeeRepository = employeeRepository;
        this.userRepository = userRepository;
        this.employeeSkillRepository = employeeSkillRepository;
        this.educationRepository = educationRepository;
        this.certificationRepository = certificationRepository;
        this.experienceRepository = experienceRepository;
        this.projectRepository = projectRepository;
        this.projectSkillRepository = projectSkillRepository;
    }

    public String extractRawText(MultipartFile file) {
        try (InputStream is = file.getInputStream()) {
            String text = tika.parseToString(is);
            return text != null ? text : "";
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Could not read the uploaded document. Please upload a valid PDF, DOC, DOCX or TXT file.", e);
        }
    }

    // ==========================================
    // RESUME ASSISTIVE PARSING
    // ==========================================

    public ResumeExtractionPreviewDTO parseResume(MultipartFile file) {
        String text = extractRawText(file);
        return parseResumeFromText(text);
    }

    public ResumeExtractionPreviewDTO parseResumeFromText(String rawText) {
        ResumeExtractionPreviewDTO preview = new ResumeExtractionPreviewDTO();
        if (rawText == null || rawText.isBlank()) {
            return preview;
        }

        String normalizedText = rawText.replaceAll("\\r\\n", "\n").replaceAll("\\r", "\n");
        String[] lines = normalizedText.split("\n");

        // 1. Email extraction
        Pattern emailPattern = Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");
        Matcher emailMatcher = emailPattern.matcher(normalizedText);
        if (emailMatcher.find()) {
            preview.setEmail(new ExtractedField<>(emailMatcher.group().trim(), "HIGH"));
        }

        // 2. Phone extraction
        Pattern phonePattern = Pattern.compile("(?:\\+?\\d{1,3}[-.\s]?)?\\(?\\d{3}\\)?[-.\s]?\\d{3}[-.\s]?\\d{4}");
        Matcher phoneMatcher = phonePattern.matcher(normalizedText);
        if (phoneMatcher.find()) {
            preview.setPhone(new ExtractedField<>(phoneMatcher.group().trim(), "HIGH"));
        }

        // 3. Name extraction (heuristic: first non-empty line with 2-4 words, no symbols)
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.length() >= 3 && trimmed.length() <= 40
                    && !trimmed.toLowerCase().contains("resume")
                    && !trimmed.toLowerCase().contains("curriculum")
                    && !trimmed.contains("@")
                    && !trimmed.matches(".*\\d.*")
                    && trimmed.split("\\s+").length >= 2
                    && trimmed.split("\\s+").length <= 4) {
                preview.setFullName(new ExtractedField<>(trimmed, "MEDIUM"));
                break;
            }
        }

        // 4. Role / Designation extraction
        Pattern rolePattern = Pattern.compile("(?i)\\b(Java Backend Developer|Backend Developer|Frontend Developer|Full Stack Developer|Software Engineer|Cloud Engineer|DevOps Engineer|Data Engineer|QA Engineer|Solutions Architect)\\b");
        Matcher roleMatcher = rolePattern.matcher(normalizedText);
        if (roleMatcher.find()) {
            preview.setDesignation(new ExtractedField<>(roleMatcher.group(), "HIGH"));
        }

        // 5. Skills extraction using canonical skills & aliases
        Set<Long> detectedSkillIds = new HashSet<>();
        List<ExtractedSkill> extractedSkills = new ArrayList<>();

        for (Skill skill : skillRepository.findAll()) {
            if (containsTerm(normalizedText, skill.getName()) && detectedSkillIds.add(skill.getId())) {
                extractedSkills.add(new ExtractedSkill(skill.getName(), null, null, "HIGH"));
            }
        }
        for (SkillAlias alias : skillAliasRepository.findAll()) {
            Skill canonical = alias.getSkill();
            if (canonical != null && containsTerm(normalizedText, alias.getAlias())
                    && detectedSkillIds.add(canonical.getId())) {
                extractedSkills.add(new ExtractedSkill(canonical.getName(), null, null, "MEDIUM"));
            }
        }
        preview.setSkills(extractedSkills);

        // 6. Education extraction
        List<ExtractedEducation> educationList = new ArrayList<>();
        // The field of study must stay on the degree's line, or it swallows the next line.
        Pattern degreePattern = Pattern.compile("(?i)\\b(B\\.Tech|Bachelor of Technology|B\\.E\\.|Bachelor of Engineering|B\\.S\\.|Bachelor of Science|M\\.S\\.|Master of Science|M\\.Tech|Master of Technology|MBA|PhD|Doctor of Philosophy)\\b(?:[ \\t]+(?:in|of)[ \\t]+([A-Za-z \\t]+))?");
        Matcher degMatcher = degreePattern.matcher(normalizedText);
        while (degMatcher.find()) {
            String degree = degMatcher.group(1).trim();
            String field = degMatcher.group(2) != null ? firstLine(degMatcher.group(2)) : null;
            String level = inferDegreeLevel(degree);

            Integer gradYear = findGraduationYear(normalizedText, degMatcher.start(), degMatcher.end(), degreePattern);

            String institution = findInstitutionNear(normalizedText, degMatcher.start(), degMatcher.end());
            educationList.add(new ExtractedEducation(degree, level, field, institution, gradYear, "MEDIUM"));
            if (educationList.size() >= 3) break;
        }
        preview.setEducation(educationList);

        // 7. Certifications extraction
        List<ExtractedCertification> certList = new ArrayList<>();
        Pattern certPattern = Pattern.compile("(?i)\\b(AWS Certified[A-Za-z0-9\\s-]+|Oracle Certified[A-Za-z0-9\\s-]+|Azure Solutions Architect|CKA|Certified Kubernetes Administrator|Scrum Master|PMP|Google Cloud Certified[A-Za-z0-9\\s-]+)\\b");
        Matcher certMatcher = certPattern.matcher(normalizedText);
        while (certMatcher.find()) {
            String certName = certMatcher.group().trim();
            String issuer = certName.toLowerCase().contains("aws") ? "Amazon Web Services" :
                    certName.toLowerCase().contains("oracle") ? "Oracle" :
                    certName.toLowerCase().contains("azure") ? "Microsoft" :
                    certName.toLowerCase().contains("google") ? "Google Cloud" : null;
            certList.add(new ExtractedCertification(certName, issuer, "HIGH"));
            if (certList.size() >= 4) break;
        }
        preview.setCertifications(certList);

        // 8. Experience extraction: one entry per date range, using only text found around it.
        List<ExtractedExperience> expList = new ArrayList<>();
        Pattern expDatePattern = Pattern.compile("(?i)\\b((?:19[89]|20[0-3])[0-9])\\s*(?:-|–|—|to)\\s*(Present|Current|Now|(?:19[89]|20[0-3])[0-9])\\b");
        Matcher expMatcher = expDatePattern.matcher(normalizedText);
        while (expMatcher.find() && expList.size() < 5) {
            String startDate = expMatcher.group(1);
            String endDateStr = expMatcher.group(2);
            boolean isCurrent = !Character.isDigit(endDateStr.charAt(0));
            String endDate = isCurrent ? null : endDateStr;

            // Look at the date line first, then the two lines above it (resumes often stack
            // "Role / Company / Dates"), then the line below.
            String[] context = surroundingLines(normalizedText, expMatcher.start(), expMatcher.end());
            List<String> above = linesAbove(normalizedText, expMatcher.start(), 2);
            List<String> nearby = new ArrayList<>();
            nearby.add(context[1]);
            nearby.addAll(above);
            nearby.add(context[2]);

            String roleTitle = null;
            for (String line : nearby) {
                Matcher roleNear = rolePattern.matcher(line);
                if (roleNear.find()) {
                    roleTitle = roleNear.group();
                    break;
                }
            }
            String company = guessCompany(nearby, expMatcher.group(), roleTitle);

            // Domain, technologies and responsibilities can't be read reliably, so they
            // are left empty rather than filled with made-up values.
            expList.add(new ExtractedExperience(
                    company,
                    roleTitle,
                    startDate,
                    endDate,
                    isCurrent,
                    null,
                    null,
                    null,
                    "LOW"
            ));
        }
        preview.setExperience(expList);

        return preview;
    }

    // ==========================================
    // APPLY VERIFIED RESUME DATA TO PROFILE
    // ==========================================

    @Transactional
    public void applyVerifiedResume(ResumeExtractionPreviewDTO verified, Authentication authentication) {
        String email = authentication.getName();
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new RuntimeException("User not found"));
        Employee employee = employeeRepository.findByUserId(user.getId())
                .orElseGet(() -> {
                    Employee e = new Employee();
                    e.setUser(user);
                    return employeeRepository.save(e);
                });

        if (verified.getFullName() != null && verified.getFullName().getValue() != null && !verified.getFullName().getValue().isBlank()) {
            user.setFullName(verified.getFullName().getValue().trim());
            userRepository.save(user);
        }

        if (verified.getPhone() != null && verified.getPhone().getValue() != null) {
            employee.setPhone(verified.getPhone().getValue().trim());
        }
        if (verified.getLocation() != null && verified.getLocation().getValue() != null) {
            employee.setLocation(verified.getLocation().getValue().trim());
        }
        if (verified.getDesignation() != null && verified.getDesignation().getValue() != null) {
            employee.setDesignation(verified.getDesignation().getValue().trim());
        }
        if (verified.getSummary() != null && verified.getSummary().getValue() != null) {
            employee.setSummary(verified.getSummary().getValue().trim());
        }
        employeeRepository.save(employee);

        // Apply verified skills
        if (verified.getSkills() != null) {
            for (ExtractedSkill es : verified.getSkills()) {
                if (es.getSkillName() != null && !es.getSkillName().isBlank()) {
                    Skill skill = skillRepository.findByNameIgnoreCase(es.getSkillName().trim())
                            .orElseGet(() -> skillRepository.save(new Skill(es.getSkillName().trim(), "General")));

                    if (!employeeSkillRepository.existsByEmployeeIdAndSkillId(employee.getId(), skill.getId())) {
                        EmployeeSkill employeeSkill = new EmployeeSkill();
                        employeeSkill.setEmployee(employee);
                        employeeSkill.setSkill(skill);
                        // Only set proficiency if user reviewed and specified, else default to 3
                        employeeSkill.setProficiency(es.getProficiency() != null ? Math.max(1, Math.min(5, es.getProficiency())) : 3);
                        employeeSkill.setYearsExperience(es.getYearsOfExperience() != null ? es.getYearsOfExperience() : 0.0);
                        employeeSkillRepository.save(employeeSkill);
                    }
                }
            }
        }

        // Apply verified education (skipping records the profile already has, so
        // applying the same resume twice doesn't create duplicates).
        if (verified.getEducation() != null) {
            List<Education> existing = new ArrayList<>(educationRepository.findByEmployeeId(employee.getId()));
            for (ExtractedEducation edu : verified.getEducation()) {
                if (isBlank(edu.getDegree())) continue;
                String degree = edu.getDegree().trim();
                String institution = orNotSpecified(edu.getInstitution());
                int year = edu.getGraduationYear() != null ? edu.getGraduationYear() : 0;

                boolean duplicate = existing.stream().anyMatch(e ->
                        degree.equalsIgnoreCase(e.getDegree())
                                && institution.equalsIgnoreCase(e.getInstitution())
                                && e.getGraduationYear() == year);
                if (duplicate) continue;

                Education e = new Education();
                e.setEmployee(employee);
                e.setDegree(degree);
                e.setDegreeLevel(!isBlank(edu.getDegreeLevel()) ? edu.getDegreeLevel().trim() : inferDegreeLevel(degree));
                e.setFieldOfStudy(orNotSpecified(edu.getFieldOfStudy()));
                e.setInstitution(institution);
                e.setGraduationYear(year); // 0 = not stated in the resume
                existing.add(educationRepository.save(e));
            }
        }

        // Apply verified certifications
        if (verified.getCertifications() != null) {
            List<Certification> existing = new ArrayList<>(certificationRepository.findByEmployeeId(employee.getId()));
            for (ExtractedCertification c : verified.getCertifications()) {
                if (isBlank(c.getName())) continue;
                String name = c.getName().trim();
                if (existing.stream().anyMatch(x -> name.equalsIgnoreCase(x.getName()))) continue;

                Certification cert = new Certification();
                cert.setEmployee(employee);
                cert.setName(name);
                cert.setIssuingOrganization(orNotSpecified(c.getIssuingOrganization()));
                // Issue date is unknown from the resume; leave it empty rather than claim "today".
                existing.add(certificationRepository.save(cert));
            }
        }

        // Apply verified experience (needs at least a company and a start date)
        if (verified.getExperience() != null) {
            List<Experience> existing = new ArrayList<>(experienceRepository.findByEmployeeId(employee.getId()));
            for (ExtractedExperience exp : verified.getExperience()) {
                if (isBlank(exp.getCompany()) || isBlank(exp.getStartDate())) continue;
                String company = exp.getCompany().trim();
                String startDate = exp.getStartDate().trim();
                String roleTitle = orNotSpecified(exp.getRoleTitle());

                boolean duplicate = existing.stream().anyMatch(x ->
                        company.equalsIgnoreCase(x.getCompany())
                                && startDate.equalsIgnoreCase(x.getStartDate())
                                && roleTitle.equalsIgnoreCase(x.getRoleTitle()));
                if (duplicate) continue;

                Experience ex = new Experience();
                ex.setEmployee(employee);
                ex.setCompany(company);
                ex.setRoleTitle(roleTitle);
                ex.setStartDate(startDate);
                ex.setEndDate(exp.getEndDate());
                ex.setCurrent(exp.isCurrent());
                ex.setDomain(isBlank(exp.getDomain()) ? null : exp.getDomain().trim());
                ex.setTechnologiesUsed(exp.getTechnologiesUsed());
                ex.setResponsibilitiesSummary(exp.getResponsibilitiesSummary());
                existing.add(experienceRepository.save(ex));
            }
        }
    }

    // ==========================================
    // JD ASSISTIVE PARSING
    // ==========================================

    public JdExtractionPreviewDTO parseJd(MultipartFile file) {
        String text = extractRawText(file);
        return parseJdFromText(text);
    }

    public JdExtractionPreviewDTO parseJdFromText(String rawText) {
        JdExtractionPreviewDTO preview = new JdExtractionPreviewDTO();
        if (rawText == null || rawText.isBlank()) {
            return preview;
        }

        preview.setDescription(rawText.length() > 1000 ? rawText.substring(0, 1000) + "..." : rawText);

        // 1. Role extraction
        Pattern rolePattern = Pattern.compile("(?i)\\b(Java Backend Developer|Backend Developer|Frontend Developer|Full Stack Developer|Software Engineer|Cloud Architect|DevOps Engineer|Data Engineer)\\b");
        Matcher roleMatcher = rolePattern.matcher(rawText);
        // Anything not found in the document is left empty (no requirement) instead of
        // being filled with a default the matcher would then enforce.
        if (roleMatcher.find()) {
            preview.setRequiredRole(roleMatcher.group());
        }
        // A job description usually opens with its title; use that rather than inventing one.
        preview.setTitle(firstLine(rawText.replaceAll("\\r", "").replaceFirst("^\\s+", "")));

        // 2. Experience required extraction
        Pattern expPattern = Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\+?\\s*(?:years?|yrs?)(?:\\s+of)?\\s+(?:experience|exp)");
        Matcher expMatcher = expPattern.matcher(rawText);
        if (expMatcher.find()) {
            try {
                preview.setMinExperienceYears(Double.parseDouble(expMatcher.group(1)));
            } catch (NumberFormatException ignored) {
                // leave unset
            }
        }

        // 3. Domain extraction
        Pattern domainPattern = Pattern.compile("(?i)\\b(Backend Development|Frontend Development|Full Stack Development|Cloud Computing|DevOps|Data Engineering|Cybersecurity|AI & Machine Learning)\\b");
        Matcher domMatcher = domainPattern.matcher(rawText);
        if (domMatcher.find()) {
            preview.setRequiredDomain(domMatcher.group());
        }

        // 4. Degree requirement extraction
        Pattern degPattern = Pattern.compile("(?i)\\b(Bachelor|Master|PhD|B\\.Tech|B\\.E\\.|B\\.S\\.|M\\.S\\.|M\\.Tech)\\b(?:'?s)?(?:\\s+(?:degree\\s+)?(?:in|of)\\s+([A-Za-z ]+))?");
        Matcher degMatcher = degPattern.matcher(rawText);
        if (degMatcher.find()) {
            preview.setRequiredDegreeLevel(inferDegreeLevel(degMatcher.group(1)));
            if (degMatcher.group(2) != null) {
                preview.setRequiredDegreeField(firstLine(degMatcher.group(2)));
            }
        }

        // 5. Skills extraction: a skill is mandatory only if it appears on a line that
        // says so, or under a "Required" / "Must have" heading.
        String[] lines = rawText.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        boolean[] mandatoryLine = markMandatoryLines(lines);

        Map<Long, ExtractedJdSkill> found = new LinkedHashMap<>();
        Map<String, Skill> terms = new LinkedHashMap<>();
        for (Skill skill : skillRepository.findAll()) {
            terms.put(skill.getName(), skill);
        }
        for (SkillAlias alias : skillAliasRepository.findAll()) {
            if (alias.getSkill() != null) {
                terms.putIfAbsent(alias.getAlias(), alias.getSkill());
            }
        }

        for (int i = 0; i < lines.length; i++) {
            for (Map.Entry<String, Skill> term : terms.entrySet()) {
                if (!containsTerm(lines[i], term.getKey())) continue;
                Skill skill = term.getValue();
                ExtractedJdSkill existing = found.get(skill.getId());
                if (existing == null) {
                    found.put(skill.getId(), new ExtractedJdSkill(skill.getName(), 3, 4, mandatoryLine[i], "HIGH"));
                } else if (mandatoryLine[i] && !existing.isMandatory()) {
                    existing.setMandatory(true);
                }
            }
        }
        preview.setSkills(new ArrayList<>(found.values()));

        return preview;
    }

    @Transactional
    public void applyVerifiedJdToProject(Long projectId, JdExtractionPreviewDTO verified, Authentication authentication) {
        String email = authentication.getName();
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new RuntimeException("Authenticated user not found"));

        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new RuntimeException("Project not found"));

        boolean isManager = project.getManager() != null && project.getManager().getUser().getId().equals(user.getId());
        boolean isAdmin = user.getRole() == User.Role.ADMIN;
        if (!isManager && !isAdmin) {
            throw new RuntimeException("You are not authorized to update this project");
        }

        if (verified.getTitle() != null && !verified.getTitle().isBlank()) {
            project.setTitle(verified.getTitle().trim());
        }
        if (verified.getDescription() != null && !verified.getDescription().isBlank()) {
            project.setDescription(verified.getDescription().trim());
        }
        if (verified.getRequiredRole() != null) {
            project.setRequiredRole(verified.getRequiredRole().trim());
        }
        project.setRoleMandatory(verified.isRoleMandatory());

        if (verified.getRequiredDomain() != null) {
            project.setRequiredDomain(verified.getRequiredDomain().trim());
        }
        project.setDomainMandatory(verified.isDomainMandatory());

        if (verified.getMinExperienceYears() != null) {
            project.setMinExperienceYears(verified.getMinExperienceYears());
        }
        project.setExperienceMandatory(verified.isExperienceMandatory());

        if (verified.getRequiredDegreeLevel() != null) {
            project.setRequiredDegreeLevel(verified.getRequiredDegreeLevel().trim());
        }
        if (verified.getRequiredDegreeField() != null) {
            project.setRequiredDegreeField(verified.getRequiredDegreeField().trim());
        }
        project.setEducationMandatory(verified.isEducationMandatory());

        if (verified.getRequiredCertification() != null) {
            project.setRequiredCertification(verified.getRequiredCertification().trim());
        }
        project.setCertificationMandatory(verified.isCertificationMandatory());

        projectRepository.save(project);

        if (verified.getSkills() != null) {
            for (ExtractedJdSkill js : verified.getSkills()) {
                if (js.getSkillName() != null && !js.getSkillName().isBlank()) {
                    Skill skill = skillRepository.findByNameIgnoreCase(js.getSkillName().trim())
                            .orElseGet(() -> skillRepository.save(new Skill(js.getSkillName().trim(), "General")));

                    ProjectSkill ps = projectSkillRepository.findByProjectIdAndSkillId(project.getId(), skill.getId())
                            .orElse(new ProjectSkill());
                    ps.setProject(project);
                    ps.setSkill(skill);
                    ps.setRequiredProficiency(Math.max(1, Math.min(5, js.getMinProficiency())));
                    ps.setImportance(Math.max(1, Math.min(5, js.getImportance())));
                    ps.setMandatory(js.isMandatory());
                    projectSkillRepository.save(ps);
                }
            }
        }
    }

    // ==========================================
    // TEXT HELPERS
    // ==========================================

    /** Skill names that are also everyday English words: matched only as written. */
    private static final Set<String> AMBIGUOUS_TERMS = Set.of("go", "rest", "node", "express", "react", "oracle");

    private static final Map<String, Pattern> TERM_PATTERNS = new java.util.concurrent.ConcurrentHashMap<>();

    private static final Pattern MANDATORY_WORDS =
            Pattern.compile("(?i)\\b(required|requirements?|must|mandatory|essential)\\b");
    private static final Pattern OPTIONAL_WORDS =
            Pattern.compile("(?i)(nice to have|good to have|preferred|optional|bonus|\\ba plus\\b|\\bis a plus\\b)");
    private static final Pattern INSTITUTION_WORDS =
            Pattern.compile("(?i)\\b(university|college|institute|school|academy|polytechnic|iit|nit)\\b");
    private static final Pattern YEAR = Pattern.compile("\\b(20[0-3][0-9]|19[89][0-9])\\b");
    private static final Pattern DATE_RANGE =
            Pattern.compile("(?i)\\b(?:19[89]|20[0-3])[0-9]\\s*(?:-|–|—|to)\\s*(?:present|current|now|(?:19[89]|20[0-3])[0-9])\\b");
    private static final Pattern SECTION_HEADING = Pattern.compile(
            "(?i)(professional\\s+)?(experience|work\\s+(experience|history)|employment(\\s+history)?|education|skills|projects|summary|profile|certifications?)\\s*:?");
    private static final Pattern MONTHS =
            Pattern.compile("(?i)\\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?\\b");

    /**
     * Whole-term match that also works for names ending in symbols (C++, C#, Node.js),
     * where a regex \b boundary never matches.
     */
    static boolean containsTerm(String text, String term) {
        if (text == null || term == null || term.isBlank()) return false;
        Pattern p = TERM_PATTERNS.computeIfAbsent(term.trim(), t -> Pattern.compile(
                "(?<![A-Za-z0-9])" + Pattern.quote(t) + "(?![A-Za-z0-9+#])",
                AMBIGUOUS_TERMS.contains(t.toLowerCase(Locale.ROOT)) ? 0 : Pattern.CASE_INSENSITIVE));
        return p.matcher(text).find();
    }

    /** Flags lines that state a requirement, directly or under a requirements heading. */
    static boolean[] markMandatoryLines(String[] lines) {
        boolean[] result = new boolean[lines.length];
        boolean inRequiredSection = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            boolean required = MANDATORY_WORDS.matcher(line).find();
            boolean optional = OPTIONAL_WORDS.matcher(line).find();
            boolean heading = line.length() <= 60
                    && (line.endsWith(":") || line.split("\\s+").length <= 6)
                    && (required || optional || line.endsWith(":"));
            if (heading) {
                inRequiredSection = required && !optional;
            }
            result[i] = !optional && (required || inRequiredSection);
        }
        return result;
    }

    private static String[] surroundingLines(String text, int start, int end) {
        int lineStart = text.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
        int lineEnd = text.indexOf('\n', end);
        if (lineEnd < 0) lineEnd = text.length();
        String current = text.substring(lineStart, lineEnd);

        String previous = "";
        int p = lineStart - 1;
        while (p > 0 && previous.isBlank()) {
            int ps = text.lastIndexOf('\n', p - 1) + 1;
            previous = text.substring(ps, p);
            p = ps - 1;
        }
        String next = "";
        int n = lineEnd + 1;
        while (n < text.length() && next.isBlank()) {
            int ne = text.indexOf('\n', n);
            if (ne < 0) ne = text.length();
            next = text.substring(n, ne);
            n = ne + 1;
        }
        return new String[]{previous.trim(), current.trim(), next.trim()};
    }

    /** Picks the company name from the date line or the lines next to it; null if unclear. */
    private static String guessCompany(List<String> lines, String dateText, String roleTitle) {
        for (String candidate : lines) {
            if (SECTION_HEADING.matcher(candidate.trim()).matches()) continue;
            String c = candidate.replace(dateText, " ");
            if (roleTitle != null) {
                c = c.replaceAll("(?i)" + Pattern.quote(roleTitle), " ");
            }
            c = MONTHS.matcher(c).replaceAll(" ");
            c = c.replaceAll("(?i)\\b(present|current|now)\\b", " ")
                    .replaceAll("[|•·,–—:()\\[\\]\\-]+", " ")
                    .replaceAll("^\\s*(?i:at|@)\\s+", "")
                    .replaceAll("\\s+", " ")
                    .trim();
            if (c.length() >= 2 && c.length() <= 80 && c.matches(".*[A-Za-z].*")
                    && !c.contains("@") && c.split(" ").length <= 8 && !c.endsWith(".")) {
                return c;
            }
        }
        return null;
    }

    /** Up to {@code count} non-blank lines above the line holding {@code start}, nearest first. */
    private static List<String> linesAbove(String text, int start, int count) {
        List<String> result = new ArrayList<>();
        int p = text.lastIndexOf('\n', Math.max(0, start - 1));
        while (p > 0 && result.size() < count) {
            int ps = text.lastIndexOf('\n', p - 1) + 1;
            String line = text.substring(ps, p).trim();
            if (!line.isEmpty()) result.add(line);
            p = ps - 1;
        }
        return result;
    }

    /** Up to {@code count} non-blank lines below the line holding {@code end}, nearest first. */
    private static List<String> linesBelow(String text, int end, int count) {
        List<String> result = new ArrayList<>();
        int n = text.indexOf('\n', end);
        while (n >= 0 && n < text.length() && result.size() < count) {
            int ne = text.indexOf('\n', n + 1);
            if (ne < 0) ne = text.length();
            String line = text.substring(n + 1, ne).trim();
            if (!line.isEmpty()) result.add(line);
            n = ne;
        }
        return result;
    }

    /**
     * The year on the degree's line, else on the next two lines (stopping at the next degree),
     * else on the line above unless that line is a date range from a job.
     */
    private static Integer findGraduationYear(String text, int start, int end, Pattern degreePattern) {
        String[] context = surroundingLines(text, start, end);
        List<String> candidates = new ArrayList<>();
        candidates.add(context[1]);
        for (String line : linesBelow(text, end, 2)) {
            if (degreePattern.matcher(line).find()) break;
            candidates.add(line);
        }
        if (!DATE_RANGE.matcher(context[0]).find()) {
            candidates.add(context[0]);
        }
        for (String line : candidates) {
            Matcher ym = YEAR.matcher(line);
            if (ym.find()) return Integer.parseInt(ym.group());
        }
        return null;
    }

    private static String findInstitutionNear(String text, int start, int end) {
        for (String line : surroundingLines(text, start, end)) {
            Matcher m = INSTITUTION_WORDS.matcher(line);
            if (m.find()) {
                String cleaned = line.replaceAll("\\b(19|20)\\d{2}\\b", " ")
                        .replaceAll("[|•·–—\\-]+", " ")
                        .replaceAll("\\s+", " ")
                        .trim();
                // If the degree sits on the same line, keep only the part naming the institution.
                int comma = cleaned.lastIndexOf(',');
                if (comma > 0 && INSTITUTION_WORDS.matcher(cleaned.substring(comma + 1)).find()) {
                    cleaned = cleaned.substring(comma + 1).trim();
                }
                return cleaned.length() > 150 ? cleaned.substring(0, 150) : cleaned;
            }
        }
        return null;
    }

    private static String firstLine(String value) {
        if (value == null) return null;
        String line = value.split("\n", 2)[0].replaceAll("\\s+", " ").trim();
        if (line.isEmpty()) return null;
        return line.length() > 100 ? line.substring(0, 100) : line;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String orNotSpecified(String value) {
        return isBlank(value) ? "Not specified" : value.trim();
    }

    private String inferDegreeLevel(String degree) {
        if (degree == null) return "BACHELOR";
        String lower = degree.toLowerCase();
        if (lower.contains("phd") || lower.contains("doctor")) return "DOCTORATE";
        if (lower.contains("master") || lower.contains("m.s") || lower.contains("mtech") || lower.contains("m.tech") || lower.contains("mba")) return "MASTER";
        if (lower.contains("diploma") || lower.contains("associate")) return "DIPLOMA";
        return "BACHELOR";
    }
}
