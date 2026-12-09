# Frontend

React single-page app for the Employee Matching Platform. For what the platform does and how to run
the whole thing, see the [main README](../README.md).

## Stack

React 19, Vite 8, React Router 7, Axios, Lucide icons and plain CSS (design tokens in `src/index.css`).

## Commands

```bash
npm install
npm run dev       # http://localhost:5173, proxies /api to http://localhost:8080
npm run lint
npm run build     # production build in dist/
npm run preview   # serve the production build locally
```

The backend must be running for anything past the landing page to work.

## Structure

```
src/
├── api/            axiosClient.js plus one module per backend area (auth, admin, employee, project, matching, documents, ...)
├── components/     Sidebar, Navbar, Modal, MatchExplanationModal, SkillAutocomplete, ProtectedRoute, ui/
├── context/        AuthContext: token and current user, kept in localStorage
├── layouts/        AuthLayout, AdminLayout, ManagerLayout, EmployeeLayout
├── pages/
│   ├── LandingPage.jsx
│   ├── auth/       LoginPage
│   ├── admin/      Dashboard, user management
│   ├── manager/    Dashboard, projects, create project, project details (candidates, team, specs), profile
│   └── employee/   Dashboard, profile, skills, experience, qualifications, resume import, projects, matches
└── routes/         Route table with role guards
```

## Conventions

- **Routing and roles.** `/admin/*`, `/manager/*` and `/employee/*` are wrapped in `ProtectedRoute`, which
  sends users to their own portal if they open another role's pages. The backend enforces the same rules.
- **API calls.** Pages call the modules in `src/api/`, never Axios directly. `axiosClient` adds the
  `Authorization: Bearer` header and logs the user out when the server answers 401.
- **First login.** Users created by an admin must change their password; `ForcePasswordChangeModal` blocks the app until they do.
- **Data loading.** Effects load data with cancellation and a reload counter, so a slow response can't
  overwrite newer data. ESLint (`react-hooks` rules) enforces this; keep `npm run lint` clean.
- **Uploads.** Resume and job-description uploads accept PDF, DOCX, DOC and TXT up to 10 MB, sent as
  multipart field `file`. Files are read and discarded; only the reviewed values are saved.

## Configuration

`VITE_API_BASE_URL` (default `/api`) sets where the API lives. It is read at build time, so rebuild
after changing it. See `.env.example`.
