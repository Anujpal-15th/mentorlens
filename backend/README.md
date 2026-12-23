# Backend (Spring Boot)

Owner: Anuj (Team Leader)

## Responsibilities
- REST API: see `docs/api-contract.md`
- Calls the runner for the student's code and the correct version, then finds the first difference between the two runs
- Calls the AI API with a strict-JSON prompt, validates the reply and retries once if invalid
- Checks that the AI's correct version passes the failing test before using it
- Calculates the score
- Saves submissions and results in PostgreSQL

## Run locally
Needs Java 17+ and PostgreSQL. All commands below run from `backend/`.

**1. Create the database** (once, for example in `psql -U postgres`):

```sql
CREATE ROLE mentorlens LOGIN PASSWORD '<your database password>';
CREATE DATABASE mentorlens OWNER mentorlens;
```

**2. Create `backend/.env`** (ignored by git, never commit it):

```properties
DB_URL=jdbc:postgresql://localhost:5432/mentorlens
DB_USER=mentorlens
DB_PASSWORD=<your database password>
# replace with at least 32 random characters; startup fails until you do
JWT_SECRET=replace-me
# the server's Gemini key; leave empty and only students with their own key get AI feedback
AI_API_KEY=
```

The file uses Java properties syntax: no quotes around values, and write a backslash as `\\`. It is read only when the server is started from `backend/`. A real environment variable wins over the same name in the file.

**3. Start the server.** Windows (PowerShell or cmd):

```
.\mvnw.cmd spring-boot:run
```

macOS, Linux or Git Bash:

```
./mvnw spring-boot:run
```

It runs on port 8080. Check it with `http://localhost:8080/api/health`, which answers `{"status":"UP"}`.

**4. Start the web app** from the repository root: `python frontend/serve.py`, then open `http://localhost:5173`. Use `localhost`, not `127.0.0.1`: the backend's CORS setting allows only the exact origin.

Submissions need the runner service on port 8000 (see `runner/README.md`). Without it they end as `FAILED`.

`./mvnw test` (Windows: `.\mvnw.cmd test`) needs no database (it uses H2) and ignores `.env`.

## Settings

| Variable | Default | What it does |
| --- | --- | --- |
| `DB_URL` | `jdbc:postgresql://localhost:5432/mentorlens` | JDBC address of the database. |
| `DB_USER` | `mentorlens` | Database user. |
| `DB_PASSWORD` | empty | Database password. |
| `JWT_SECRET` | none, **required** | Signs login tokens. At least 32 bytes, or startup fails. |
| `AI_API_KEY` | none | The server's Gemini API key. Without it, only students who saved their own key get AI feedback, and startup logs a warning. |
| `AI_GLOBAL_DAILY_LIMIT` | `300` | AI calls a day on the server's key, across all students. Students using their own key are not counted. |
| `AI_KEY_SECRET` | derived from `JWT_SECRET` | Encrypts the API keys students save. At least 32 characters when set, or startup fails. Without it, changing `JWT_SECRET` makes saved keys unreadable. |
| `app.ai.model` (or `APP_AI_MODEL`) | `gemini-flash-latest` | AI model name. |
| `app.runner.url` (or `APP_RUNNER_URL`) | `http://localhost:8000` | Address of the runner service. |
| `SERVER_ADDRESS` | `127.0.0.1` | Which network address the server listens on. The default answers only this computer; `0.0.0.0` opens it to the network, so use HTTPS in front of it. |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173,http://127.0.0.1:5173` | Comma-separated exact origins allowed to call the API. A wildcard stops startup. |
| `ALLOWED_EMAIL_DOMAIN` | none | When set, only emails at exactly this domain can register. When unset, registration is open. |

The `app.*` names are properties: in `.env` write them in the dotted form, and as environment variables use the upper-case form.

Limits on `/api/auth/**` are per IP, in memory, and for one instance. Behind a trusted proxy, set `server.forward-headers-strategy=native` so the limit sees real client addresses. Do not use `framework`, and do not set this without a trusted proxy in front: clients could then fake their address.

## Pilot groups
Assign pilot groups with `scripts/set-pilot-group.sql` before students start. The group is applied when a submission is processed, so results that already exist do not change and a student moved later will have seen both kinds of feedback.

## Secrets
Never commit API keys. Put them in environment variables or a local `.env` file (already in `.gitignore`).
