# UniVerse — Deployment Guide (Railway + Vercel)

This guide takes you from the files in this folder to a live website, step by
step. Read it top to bottom. Each step says exactly what to click or type.

```
┌─────────────┐   API calls    ┌──────────────────┐   SQL    ┌──────────────┐
│   VERCEL    │ ─────────────► │     RAILWAY      │ ───────► │   RAILWAY    │
│  frontend   │   (HTTPS)      │  Java backend    │          │  PostgreSQL  │
│ (HTML/JS)   │ ◄───────────── │  (Spring Boot)   │ ◄─────── │   database   │
└─────────────┘                └──────────────────┘          └──────────────┘
```

You will do things in this order:
  1. Prepare the database dump (one command on YOUR computer)
  2. Push the code to GitHub
  3. Railway: create the PostgreSQL database
  4. Railway: load your data into that database
  5. Railway: deploy the Java backend
  6. Vercel: deploy the frontend
  7. Connect the two (CORS + backend URL)
  8. Test

────────────────────────────────────────────────────────────────────────
## ⚠️ SECURITY FIRST — do this before anything else
────────────────────────────────────────────────────────────────────────

The original `.env` file contained real secrets that have now been exposed.
Treat all of these as COMPROMISED and replace them:

1. **Gmail App Password** (`cnsypjqyfvlnhxqz`): go to
   https://myaccount.google.com/apppasswords , DELETE that app password, and
   create a new one if you still want email.
2. **JWT secret**: use the fresh one below (or generate your own with
   `openssl rand -base64 64`). A fresh secret has already been generated for
   you — see `FRESH_JWT_SECRET.txt` in this folder.
3. **Database password** (`sofsofdaf223`): you won't reuse this — Railway
   generates a brand-new password for its database automatically.

The real `.env` has been REMOVED from this package. A safe template named
`.env.example` is included instead. Secrets now live only in the Railway
dashboard, never in your code.

────────────────────────────────────────────────────────────────────────
## STEP 1 — Prepare the database dump (on YOUR computer)
────────────────────────────────────────────────────────────────────────

Your `project.sql` is a **PostgreSQL 18 custom-format dump** (a binary file).
It can't be loaded directly into Railway and contains a `CREATE DATABASE`
line that won't work there. You need to convert it to a clean SQL file using
**PostgreSQL 18's tools** (you already have PG18 — it's what made this dump).

**Easiest — use the included one-click script** (it finds pg_restore for you
and sanity-checks the result):
- **Windows**: double-click `convert-db.bat`
- **Mac / Linux**: run `bash convert-db.sh`

**Or do it manually** — open a terminal IN this folder and run:

**On Windows (PowerShell):**
```powershell
pg_restore --no-owner --no-privileges --no-acl -f railway_schema.sql project.sql
```

**On Mac / Linux:**
```bash
pg_restore --no-owner --no-privileges --no-acl -f railway_schema.sql project.sql
```

If `pg_restore` isn't found, use the full path to your PG18 install, e.g. on
Windows: `"C:\Program Files\PostgreSQL\18\bin\pg_restore.exe"`.

This produces **`railway_schema.sql`** — a plain text file that creates the
`uni_sys` schema, all 48 tables, and loads your data. Open it and confirm the
top has `CREATE SCHEMA uni_sys;` and there is NO `CREATE DATABASE` line (the
flags above strip the database/owner noise). You'll load this file in Step 4.

> Why this step can't be skipped: the binary dump needs PG18 to unpack. Once
> converted, the plain `.sql` works on any Postgres, including Railway's.

────────────────────────────────────────────────────────────────────────
## STEP 2 — Push the code to GitHub
────────────────────────────────────────────────────────────────────────

Both Railway and Vercel deploy from a GitHub repo. Put this whole `fixed`
folder into one repo.

1. Create a new EMPTY repo on https://github.com/new (e.g. `universe`).
   Do NOT add a README or .gitignore there (we already have one).
2. In a terminal in this folder:
   ```bash
   git init
   git add .
   git commit -m "Deploy-ready UniVerse"
   git branch -M main
   git remote add origin https://github.com/YOUR_USERNAME/universe.git
   git push -u origin main
   ```
3. Verify on GitHub that `.env` is **NOT** present (only `.env.example`
   should be there). The `.gitignore` prevents it, but double-check.

> The repo will contain: `frontend/`, `university-backend/`, `project.sql`,
> and your converted `railway_schema.sql` if you put it here. That's fine —
> none of those contain live secrets anymore.

────────────────────────────────────────────────────────────────────────
## STEP 3 — Railway: create the PostgreSQL database
────────────────────────────────────────────────────────────────────────

1. Go to https://railway.app and open (or create) a project.
2. Click **+ New** → **Database** → **Add PostgreSQL**.
3. Wait ~30s for it to provision. Click the Postgres service → **Variables**
   tab. You'll see `PGHOST`, `PGPORT`, `PGUSER`, `PGPASSWORD`, `PGDATABASE`,
   and `DATABASE_URL`. You don't need to copy these by hand — Step 5 wires
   them automatically.

────────────────────────────────────────────────────────────────────────
## STEP 4 — Railway: load your data into the database
────────────────────────────────────────────────────────────────────────

You need to run `railway_schema.sql` (from Step 1) against the Railway DB.
Easiest method using the Railway CLI:

1. Install the CLI: https://docs.railway.app/guides/cli  (e.g. `npm i -g
   @railway/cli`), then `railway login`.
2. In your project folder: `railway link` (pick your project).
3. Connect a psql shell to the Railway database:
   ```bash
   railway connect Postgres
   ```
   This opens a `psql` prompt connected to the cloud DB.
4. From that prompt, load your file:
   ```sql
   \i railway_schema.sql
   ```
   Watch for errors. `CREATE SCHEMA`, `CREATE TABLE`, `INSERT`/`COPY` lines
   should scroll by. When it finishes, verify:
   ```sql
   SET search_path TO uni_sys;
   \dt
   ```
   You should see your ~48 tables. Type `\q` to exit.

> No CLI? Alternative: copy the DB connection string from Railway
> (Postgres → Variables → `DATABASE_URL`) and run from your machine:
> `psql "PASTE_DATABASE_URL_HERE" -f railway_schema.sql`

────────────────────────────────────────────────────────────────────────
## STEP 5 — Railway: deploy the Java backend
────────────────────────────────────────────────────────────────────────

1. In the SAME Railway project, click **+ New** → **GitHub Repo** → pick your
   `universe` repo.
2. Railway will detect the repo. You must point it at the backend subfolder:
   open the new service → **Settings** → set **Root Directory** to
   `university-backend`.
   - Railway will find the `Dockerfile` there and build with it. (The
     Dockerfile builds the Spring Boot JAR and runs it. No extra config.)
3. Go to the service's **Variables** tab and add these (click "New Variable"
   for each). Use Railway's reference syntax for the DB ones so they auto-link
   to your Postgres service:

   | Variable | Value |
   |---|---|
   | `DB_URL` | `jdbc:postgresql://${{Postgres.PGHOST}}:${{Postgres.PGPORT}}/${{Postgres.PGDATABASE}}` |
   | `DB_USERNAME` | `${{Postgres.PGUSER}}` |
   | `DB_PASSWORD` | `${{Postgres.PGPASSWORD}}` |
   | `JWT_SECRET` | *(paste the value from `FRESH_JWT_SECRET.txt`)* |
   | `JWT_EXPIRATION_MS` | `86400000` |
   | `JWT_PENDING_EXPIRATION_MS` | `300000` |
   | `CORS_ALLOWED_ORIGINS` | *(leave blank for now — you'll set it in Step 7)* |
   | `UPLOAD_DIR` | `./uploads` |

   You chose to keep Gmail for password-reset emails, so ALSO add these
   (create a NEW Gmail App Password first at
   https://myaccount.google.com/apppasswords — the old one is compromised):

   | Variable | Value |
   |---|---|
   | `MAIL_HOST` | `smtp.gmail.com` |
   | `MAIL_PORT` | `587` |
   | `MAIL_USERNAME` | `mytestsubject13@gmail.com` *(or your own Gmail)* |
   | `MAIL_PASSWORD` | *(your NEW 16-char app password, no spaces)* |
   | `MAIL_FROM` | *(same as MAIL_USERNAME)* |

   `FRONTEND_RESET_URL` you'll set in Step 7 once you have the Vercel URL.

   > Note: the `DB_URL` value MUST start with `jdbc:postgresql://`. Railway's
   > own `DATABASE_URL` starts with `postgresql://` (no `jdbc:`) and will NOT
   > work if used directly — that's why we build `DB_URL` from the parts.

4. The app needs a public URL: service → **Settings** → **Networking** →
   **Generate Domain**. Copy the URL it gives you, e.g.
   `https://university-backend-production-xxxx.up.railway.app`.
   You DON'T set a port — the Dockerfile already reads Railway's `PORT`.
5. Railway redeploys on each change. Watch **Deploy Logs**. Success looks
   like `Started UniversityBackendApplication`. Test it in your browser:
   ```
   https://YOUR-BACKEND.up.railway.app/actuator/health
   ```
   should return `{"status":"UP"}`.

────────────────────────────────────────────────────────────────────────
## STEP 6 — Vercel: deploy the frontend
────────────────────────────────────────────────────────────────────────

1. FIRST, point the frontend at your backend. Open
   `frontend/assets/js/env.js` and change the URL to your Railway backend
   (NO trailing slash, NO `/api`):
   ```js
   window._ENV = {
     BACKEND: 'https://YOUR-BACKEND.up.railway.app'
   };
   ```
   Commit and push this change:
   ```bash
   git add frontend/assets/js/env.js
   git commit -m "Point frontend at Railway backend"
   git push
   ```
2. Go to https://vercel.com → **Add New** → **Project** → import your
   `universe` repo.
3. In the import screen:
   - **Root Directory**: click "Edit" and set it to `frontend`.
   - **Framework Preset**: "Other" (it's plain static HTML).
   - Build/Output settings: leave empty (no build needed).
4. Click **Deploy**. After ~30s you get a URL like
   `https://universe-xxxx.vercel.app`. Copy it.
   Visiting it sends you to `login.html` (via the included `vercel.json`).

────────────────────────────────────────────────────────────────────────
## STEP 7 — Connect them (CORS) — REQUIRED or login will fail
────────────────────────────────────────────────────────────────────────

The backend rejects browser requests from unknown origins. Tell it to trust
your Vercel URL:

1. Railway → backend service → **Variables** → set:
   ```
   CORS_ALLOWED_ORIGINS = https://universe-xxxx.vercel.app
   ```
   (your real Vercel URL, no trailing slash; comma-separate if you have more
   than one, e.g. a custom domain).
2. Also set, if using email:
   ```
   FRONTEND_RESET_URL = https://universe-xxxx.vercel.app/reset-password.html
   ```
3. Railway auto-redeploys. Wait for it to finish.

────────────────────────────────────────────────────────────────────────
## STEP 8 — Test
────────────────────────────────────────────────────────────────────────

1. Open your Vercel URL. You should land on the login page.
2. Open the browser dev console (F12) → Network tab, then try to log in.
   - Requests should go to `https://YOUR-BACKEND.up.railway.app/api/...`
     and return 200, not be blocked by CORS.
3. If login works and the dashboard loads with data, you're live. 🎉

────────────────────────────────────────────────────────────────────────
## Troubleshooting
────────────────────────────────────────────────────────────────────────

- **CORS error in console** ("blocked by CORS policy"): `CORS_ALLOWED_ORIGINS`
  doesn't exactly match your Vercel URL. Check for trailing slash / http vs
  https. Redeploy backend after changing.
- **Backend won't start, logs mention `JWT_SECRET`**: you didn't set it. The
  app refuses to start without `JWT_SECRET`.
- **DB connection refused / auth failed**: `DB_URL` must start with
  `jdbc:postgresql://`. Re-check the three DB variables use the
  `${{Postgres.*}}` references.
- **Login "fails" but no error**: the database is empty — Step 4 didn't load.
  Reconnect with `railway connect Postgres`, run `SET search_path TO uni_sys;
  \dt` and confirm tables + rows exist.
- **Tables exist but app says "relation does not exist"**: the schema is
  `uni_sys` (set in `application.properties`). Make sure your dump created the
  `uni_sys` schema, not `public`.
- **Uploaded files (avatars, assignments) disappear after a redeploy**:
  expected — Railway's filesystem is ephemeral. To keep files, add a Railway
  **Volume** mounted at `/app/uploads` and set `UPLOAD_DIR=/app/uploads`.

────────────────────────────────────────────────────────────────────────
## What was changed from your original upload
────────────────────────────────────────────────────────────────────────

- **Added** `frontend/assets/js/env.js` — single place to set the backend URL.
- **Edited** all 36 frontend HTML pages to load `env.js` before `api.js`.
- **Edited** `discussion.html`, `messages.html`, `teacher-resources.html`,
  `course-detail.html` — replaced hardcoded `http://localhost:8080` fallbacks
  with the configurable `window._ENV.BACKEND` value.
- **Added** `frontend/vercel.json` — redirects `/` to `login.html`.
- **Added** `university-backend/Dockerfile` + `.dockerignore` — so Railway can
  build the Java app.
- **Added** `university-backend/.env.example` — safe template (no secrets).
- **Removed** `university-backend/.env` — it held live secrets. Set these as
  variables in Railway instead.
- **Removed** `university-backend/target/` and `backups/` — build artifacts.
- **Added** root `.gitignore` and `FRESH_JWT_SECRET.txt`.
- **Left untouched**: all Java source, `project.sql`, your `pom.xml`, app logic.
```
