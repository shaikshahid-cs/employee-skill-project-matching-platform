# Employee Matching Platform

An internal web application that matches employees to projects. Employees keep a profile of skills, education, certifications and work history (typed in, or pre-filled from an uploaded resume). Managers create projects with requirements (typed in, or pre-filled from a job description) and get every active employee ranked against them, with an explanation of each score. Admins create the accounts.

## Running it locally

Requirements: Java 21+, Node.js 20+, MySQL 8 with a database named `employee_matching_1`.

1. **Backend secrets.** Copy `backend/employee-matching_1/.env.example` to `backend/employee-matching_1/.env` and fill it in:
   - `DB_PASSWORD`: your MySQL password (`DB_URL` and `DB_USERNAME` have defaults).
   - `JWT_SECRET`: at least 32 random characters. The backend refuses to start without it.
   - `ADMIN_INITIAL_PASSWORD` (optional): only used the first time, when no admin exists. Leave it blank and a one-time password is generated and printed in the startup log. The first admin must change it at first login.

   `.env` is git-ignored. Environment variables with the same names work too.
2. **Start the backend** (port 8080). From the repository root:
   ```
   npm run dev:backend
   ```
   Tables are created and updated automatically (`ddl-auto=update`), and a starter skill catalog is seeded.
3. **Start the frontend** (port 5173, proxies `/api` to 8080):
   ```
   cd frontend
   npm install
   npm run dev
   ```

Tests: `mvnw test` in `backend/employee-matching_1` (the `contextLoads` test needs MySQL and `.env`), and `npm run lint` in `frontend`.

## Architecture

```mermaid
graph TD
    Client["React 19 + Vite SPA<br/>(React Router 7, Axios, Lucide)"]
    API["Spring Boot 4 REST API<br/>(Spring Security + JWT)"]
    Services["Services and matching engine"]
    Tika["Apache Tika<br/>(text from PDF / DOC / DOCX / TXT)"]
    DB[("MySQL<br/>employee_matching_1")]

    Client <-->|"JSON over HTTP, Bearer token"| API
    API --> Services
    Services --> Tika
    Services -->|Spring Data JPA| DB
```

- **Backend** (`backend/employee-matching_1`): Java 21, Spring Boot 4.1, Spring Security with stateless JWT (jjwt 0.12), BCrypt passwords, Spring Data JPA on MySQL, Apache Tika 3.2 for reading uploaded documents.
- **Frontend** (`frontend`): React 19, Vite 8, React Router 7 with role-guarded layouts per portal, an Axios client that attaches the token and logs the user out on a 401, plain CSS.

## Data model

```mermaid
erDiagram
    USER ||--o| EMPLOYEE_PROFILE : "has"
    USER ||--o| MANAGER_PROFILE : "has"
    EMPLOYEE_PROFILE ||--o{ EMPLOYEE_SKILL : "has"
    EMPLOYEE_PROFILE ||--o{ EDUCATION : "has"
    EMPLOYEE_PROFILE ||--o{ CERTIFICATION : "has"
    EMPLOYEE_PROFILE ||--o{ EXPERIENCE : "has"
    MANAGER_PROFILE ||--o{ PROJECT : "owns"
    PROJECT ||--o{ PROJECT_SKILL_REQ : "requires"
    PROJECT ||--o{ PROJECT_ASSIGNMENT : "staffed by"
    EMPLOYEE_PROFILE ||--o{ PROJECT_ASSIGNMENT : "assigned to"
    PROJECT ||--o{ MATCH_RESULT : "scored in"
    EMPLOYEE_PROFILE ||--o{ MATCH_RESULT : "scored in"
    SKILL ||--o{ EMPLOYEE_SKILL : ""
    SKILL ||--o{ PROJECT_SKILL_REQ : ""
    SKILL ||--o{ SKILL_ALIAS : "known as"
```

| Entity | Purpose |
| :--- | :--- |
| `User` | Login, role (`EMPLOYEE`, `MANAGER`, `ADMIN`), active flag, must-change-password flag |
| `Employee` / `Manager` | Profile attached to a user |
| `Skill`, `SkillAlias` | Skill catalog; aliases such as "K8s" resolve to "Kubernetes" |
| `EmployeeSkill` | Employee's skill with proficiency 1–5 and years |
| `Education`, `Certification`, `Experience` | Employee qualifications and work history |
| `Project` | Requirements: role, domain, minimum years, degree level and field, certification; each can be marked mandatory. Empty means "no requirement". |
| `ProjectSkill` | Required skill with minimum proficiency, importance 1–5 and a mandatory flag |
| `ProjectAssignment` | Employee staffed on a project |
| `MatchResult` | Latest score for an employee–project pair, one row per pair, with a JSON breakdown |

## Matching engine (`MatchResultService`)

Each employee–project pair is scored out of 100 across six dimensions:

| Dimension | Max points | How it is scored |
| :--- | ---: | :--- |
| Skills | 35 | For each required skill, `min(1, employee proficiency / required proficiency)`, weighted by importance. Aliases count. No required skills gives full marks. |
| Experience | 20 | 14 × `min(1, employee years / required years)`, plus up to 6 for past roles or domains matching the project (full 6 if the project names neither). |
| Role | 15 | Designation matches the required role: 15; a past role matches: 12.75; same role family (e.g. both "engineer"): 9; otherwise 3. No role required gives full marks. |
| Education | 12 | Degree level (8) + field of study (4). Nothing required gives full marks. |
| Certifications | 10 | Holds the required certification: 10; other active certifications: 4; none: 0. With no specific requirement: 2+ active certifications 10, one 7, none 3. |
| Domain | 8 | Primary domain matches: 8; past experience in it: 6; partial match: 4; otherwise 1.5. No domain required gives full marks. |

If any requirement marked **mandatory** is not met, the score is capped at 40. The explanation endpoints return the points per dimension, strengths, gaps, matched and missing skills, and the failed mandatory checks. Deactivated employees are not ranked.

## Document assistance

Uploads are read in memory with Tika and never stored.

- **Resume** (`/api/employee/resume/extract`): name, email, phone, designation, catalog skills (case-insensitive, with English-word skill names like "Go" or "REST" matched only as written), degrees with field and institution when stated, known certifications, and work history (company, role and years taken from the lines around each date range). Fields that can't be found are left empty. The employee reviews the preview, can remove entries, then applies it (`/apply`); records already on the profile are skipped.
- **Job description** (`/api/manager/jd/extract`): role, minimum years, domain, degree level and field, and catalog skills. A skill is marked mandatory only when its line says so ("required", "must") or it sits under a requirements heading; "nice to have" / "a plus" lines are optional.

## Access control

Every route requires a valid token except `POST /api/auth/login` and `/api/auth/logout`. A missing or expired token gets 401. The role is read from the database on every request.

| Routes | Who |
| :--- | :--- |
| `/api/admin/**` | Admin |
| `/api/employee/**`, `/api/employees/**`, `/api/certifications/**`, `/api/projects/recommendations` | Employee |
| `/api/manager/**`, `/api/managers/**` | Manager |
| `POST /api/skills` | Manager, admin |
| `/api/skills` (read), `/api/projects/open`, `/api/match-results/**`, `/api/auth/me`, `/api/auth/change-password` | Any signed-in user |

Services also check ownership: managers only see and change their own projects, employees only their own records, and match results are visible to the employee, the project's manager and admins.

## Frontend structure

```
frontend/src/
├── api/          Axios client and one module per backend area
├── components/   Modals (match explanation, forced password change), sidebar, navbar, skill autocomplete, UI primitives
├── context/      AuthContext: token and user in localStorage, logout on 401
├── layouts/      Employee, Manager, Admin and Auth layouts
├── pages/
│   ├── LandingPage.jsx
│   ├── auth/       Login
│   ├── employee/   Dashboard, profile, skills, experience, qualifications, resume, projects, matches
│   ├── manager/    Dashboard, profile, projects, create project, project details and candidates
│   └── admin/      Dashboard, user management
└── routes/AppRoutes.jsx   Routes with role guards
```

## Known limitations

- Viewing recommendations or a project's candidates recalculates and saves match results, so those GET requests write to the database.
- Resume and job-description extraction is pattern-based. It works for conventionally formatted documents and leaves fields empty when unsure, so users should review the preview.
- Dates on certifications and experience are stored as text (ISO `yyyy-mm-dd` from the forms).
