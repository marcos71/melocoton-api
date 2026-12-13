# melocoton-api

REST API for Melocotón, a management app for a ceramics workshop: class slots and bookings with capacity, attendance, make-up classes, pieces and their firing status, payments, and an AI idea assistant.

Design documents and the development plan live in `../docs/` (in Spanish). Code naming follows `../docs/glosario_en.md`.

## Stack

Kotlin · Java 21 · Spring Boot 4 · Gradle (Kotlin DSL) · Spring Data JPA · Flyway · PostgreSQL 17.

## Requirements

- JDK 21
- A local PostgreSQL 17 with the `melocoton_dev` and `melocoton_test` databases and the `melocoton_owner` and `melocoton_app` roles

## Setup

1. Copy `.env.example` to `.env` and fill in the passwords.
2. Run the commands below from this folder.

## Commands (Windows)

```
gradlew.bat bootRun     # start the API on http://localhost:8080
gradlew.bat test        # run the tests (uses melocoton_test)
gradlew.bat build       # compile, test and package
gradlew.bat updateOpenApi   # regenerate openapi/openapi.json after changing the API
```

With the API running:

- Health check: http://localhost:8080/api/v1/health
- Swagger UI: http://localhost:8080/swagger-ui.html

## API contract

`openapi/openapi.json` is the contract the PWA generates its types from. A test fails when it no longer matches the API; regenerate it with `gradlew.bat updateOpenApi`, review the diff and commit it.

## Operations

Production runs on Render (Docker, free plan), Supabase (PostgreSQL), the Gmail API for email and a GitHub Actions timer. Nothing here is provisioned by the code: this section is the checklist.

### Environment variables

| Variable | Lives in | Notes | Rotation |
| --- | --- | --- | --- |
| `PORT` | Render | Set by Render | none |
| `DB_URL` | Render | Supabase pooler, session mode, port 5432, `sslmode=require` | on change |
| `DB_OWNER_USER`, `DB_OWNER_PASSWORD` | Render | Owner role, runs the migrations | 180 days |
| `DB_APP_USER`, `DB_APP_PASSWORD` | Render | Login of the API. With the pooler: `melocoton_app.<project-ref>` | 180 days |
| `DB_APP_ROLE` | Render | `melocoton_app`. Needed because the pooler login differs from the role that gets the `GRANT` | none |
| `CORS_ALLOWED_ORIGIN` | Render | Origin of the PWA | on change |
| `JWT_SECRET` | Render | Base64, at least 32 bytes | 180 days |
| `JOBS_SERVICE_TOKEN` | Render and GitHub (secret) | At least 32 characters | 90 days |
| `API_BASE_URL` | GitHub (repository variable) | URL of the API, no trailing slash | on change |
| `MAIL_FROM`, `GMAIL_CLIENT_ID`, `GMAIL_CLIENT_SECRET`, `GMAIL_REFRESH_TOKEN` | Render | Set all four or none | 180 days, and at once if the Google password changes |
| `API_DOCS_ENABLED` | Render | Leave unset: Swagger UI and `/v3/api-docs` stay closed | none |
| `BOOTSTRAP_LEAD_TEACHER_NAME`, `_EMAIL`, `_PHONE`, `_PASSWORD` | Render | Only for the first deploy, see below | remove after use |

`.env.example` lists them all. Never commit a `.env`.

### Supabase checklist

- Create the roles `melocoton_owner` and `melocoton_app`. Do not use `postgres` as the owner.
- `GRANT CREATE ON SCHEMA public TO melocoton_owner;`
- Use the pooler in **session mode on port 5432**. Never transaction mode on port 6543: it loses the `lock_timeout` and `statement_timeout` set in `connection-init-sql` and breaks Flyway's advisory lock.
- The direct host is IPv6-only and Render has no outbound IPv6, so the direct host does not work from Render.
- Keep `sslmode=require` in `DB_URL`.
- Disable the Data API, or check that this returns no rows:

```sql
SELECT grantee, table_name FROM information_schema.role_table_grants
WHERE grantee IN ('anon', 'authenticated') AND table_schema = 'public';
```

### Render

- Runtime: Docker, using the `Dockerfile` of this repository.
- Health check path: `/api/v1/health`.
- Load the variables of the table above.
- Auto-deploy from `main` runs no tests until there is CI: run `gradlew.bat build` before merging.

### First lead teacher account (D-30)

No migration creates it. Set the four `BOOTSTRAP_LEAD_TEACHER_*` variables, deploy, log in, then **remove the variables** from Render. While they stay set, each start only logs a warning.

### Check of the client IP (DI-36)

After the first deploy, confirm the login limit counts the real client and not the proxy:

1. Temporarily set `LOGGING_LEVEL_ORG_APACHE_CATALINA_VALVES_REMOTEIPVALVE=DEBUG`.
2. Do one login and confirm the resolved remote address in the log is your public IP, not a 10.x or a Cloudflare address.
3. Send 31 bad logins: the 31st must get 429. The same from a phone on mobile data must get 401.
4. Remove the variable.

If the rightmost hop is not a private address, `server.tomcat.remoteip.trusted-proxies` is a follow-up.

### Email through Gmail

Setup in Google Cloud:

1. Create a project and enable the Gmail API.
2. OAuth consent screen: type External, with only the scope `https://www.googleapis.com/auth/gmail.send`.
3. **Publish the app ("In production").** In "Testing" the refresh tokens expire after 7 days. The app stays unverified, so the consent screen shows a warning that you accept once, for your own account.
4. Create an OAuth client. Get the refresh token with OAuth Playground: in its settings use "your own OAuth credentials" and request offline access, and add the Playground's redirect URI to the client.
5. Load `MAIL_FROM`, `GMAIL_CLIENT_ID`, `GMAIL_CLIENT_SECRET` and `GMAIL_REFRESH_TOKEN` in Render.

When the refresh token stops working: Google revokes it when the account password changes or the app's access is revoked. The symptom is an ERROR log with `renew GMAIL_REFRESH_TOKEN`. Repeat step 4 and update the variable.

A personal Gmail account sends about 500 emails per day.

**Mail disabled:** without the Gmail variables the API starts, logs a WARN, and every email logs an ERROR. Invitations and password resets are **not** delivered. With only some of the variables the API does not start.

A retry after a timeout can deliver the same email twice: Gmail has no idempotency key.

### Timer (GitHub Actions)

`.github/workflows/scheduled-jobs.yml` calls the jobs: four every 15 minutes, three at 23:59 Buenos Aires. It needs the secret `JOBS_SERVICE_TOKEN` and the variable `API_BASE_URL`.

- The repository is public, so Actions minutes are free.
- **GitHub disables scheduled workflows after 60 days without repository activity.** Re-enable it from the Actions tab or push a commit. Check monthly.
- GitHub may start a run late or skip one; the jobs are idempotent and the next run makes up what was missed.
- A failed run emails the owner of the repository.

Run a job by hand: the "Run workflow" button in Actions, with the input `jobs` (for example `close-attendance expire-absences`), or from a shell:

```
API_BASE_URL=https://<api> JOBS_SERVICE_TOKEN=<token> scripts/run-jobs.sh close-attendance
```

### Rotating secrets

- `JWT_SECRET`: change it in Render. It closes every session.
- `JOBS_SERVICE_TOKEN`: change it in Render first, then the GitHub secret. Runs in between fail with 401 and are safe to rerun.
- Database passwords: `ALTER ROLE ... PASSWORD ...`, then the variable in Render, then a redeploy.
- Gmail: repeat step 4 of the Gmail setup and update the variables.

### Manual backup

Supabase free has no backups. As the owner role, against the pooler:

```
pg_dump "postgresql://melocoton_owner.<project-ref>:<password>@aws-0-<region>.pooler.supabase.com:5432/postgres?sslmode=require" -Fc -f melocoton-YYYY-MM-DD.dump
```

The file holds personal data: keep it outside any repository and never commit it. To restore (CP-31), create an empty database, then `pg_restore --no-owner -d <database-url> melocoton-YYYY-MM-DD.dump`, and start the API against it.
