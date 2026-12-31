# Running the Nimbo portfolio demo on a separate notebook

This is an isolated, simulated demo, not a production banking system.
Never import your development database or request real Pix keys, card information,
banking credentials or real money.

## What runs

- PostgreSQL 16 on a private Docker network, with a dedicated named volume.
- Java 21/Spring Boot packaged by Maven in a non-root runtime container.
- The compiled React/TypeScript frontend served by Nginx. Its `/api/` requests use
  the same prefix as Vite and are forwarded to Spring Boot without CORS.
- Only Nginx is bound to **127.0.0.1:8088** on the host. There is no public listener,
  port forward, cloud tunnel, or exposed database/API in this configuration.

Development and release use different Compose projects and databases. Do not copy
the development environment file or PostgreSQL data directory to the notebook.

## Prerequisites

Linux: Docker Engine and Docker Compose v2 from the official Docker packages.
Windows: Docker Desktop with WSL 2 and virtualization enabled; keep the application
running and configure automatic startup if using it as a service host. Use the
same Docker Compose commands from PowerShell. There is no need to install Java,
Node or PostgreSQL directly on the host.

A wired connection and stable power are preferable. Do not disable sleep,
update the operating system or expose a service remotely without choosing the
appropriate power/security settings for that notebook.

## Local smoke test first

Copy the **current working tree** (including new, not-yet-committed source files)
or a reviewed release commit onto the notebook. Open a terminal at the repo root.
Create a fresh local-only environment file:

Linux/macOS:

```bash
cp .env.release.example .env.release
openssl rand -hex 32
```

Windows PowerShell:

```powershell
Copy-Item .env.release.example .env.release
[Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
```

Edit `.env.release` and paste the generated password after
`NIMBO_RELEASE_DB_PASSWORD=`. Never reuse a password from `.env`. Keep the file
out of version control. Then run from the repository root:

```bash
docker compose --env-file .env.release -f compose.release.yaml config --quiet
docker compose --env-file .env.release -f compose.release.yaml up -d --build
docker compose --env-file .env.release -f compose.release.yaml ps
docker compose --env-file .env.release -f compose.release.yaml logs --tail=100 backend
```

The first build downloads official base images and Maven/npm dependencies, then
runs Flyway against a new simulated database. Wait for the backend startup to
finish, then open **http://localhost:8088** (not 127.0.0.1, because local WebAuthn
uses the localhost relying-party ID). Smoke-test the frontend with a fictitious
account and verify sign-in, a simulated movement and the statement.

Linux/macOS: `curl -fsS http://localhost:8088/api/auth/csrf`

Windows: `curl.exe --fail http://localhost:8088/api/auth/csrf`

This must return a CSRF JSON object, not HTML. Additionally check
`/api/auth/me` in a fresh browser/session: it must require authentication.

If port 8088 is occupied, choose a different `NIMBO_RELEASE_PORT` **and**
update `NIMBO_RELEASE_ORIGINS` to the same localhost port.

## Stop, restart and update

```bash
docker compose --env-file .env.release -f compose.release.yaml stop
docker compose --env-file .env.release -f compose.release.yaml up -d
```

After receiving a reviewed source update, run `up -d --build` again. The named
PostgreSQL volume persists; Flyway applies migrations once. Never run
`down -v` unless deliberately deleting all demo accounts. Java sessions and
short-lived authorization tokens are in memory, so users will be signed out
after backend restart.

To take a database backup without redirecting binary output in PowerShell:

```bash
docker compose --env-file .env.release -f compose.release.yaml exec -T postgres sh -c 'pg_dump -Fc -U "$POSTGRES_USER" -f /tmp/nimbo-demo.dump "$POSTGRES_DB"'
docker compose --env-file .env.release -f compose.release.yaml cp postgres:/tmp/nimbo-demo.dump ./nimbo-demo.dump
```

Move that dump to a private backup location, outside the source checkout.
A backup may still contain test-user information; do not upload it publicly.

## Before any public internet deployment (not performed here)

The local release intentionally has no public origin or trusted forwarded headers.
For the separately reviewed public-mode candidate, see the [isolated proxy and
security validation procedure](../deploy/PUBLIC_PROXY.md). It uses a fresh
public-only database, no published host ports, explicit trusted peers, HTTPS-only
cookies and WebAuthn origin, application and proxy rate limits, and resource caps.
Never attach an internet tunnel until the private checks pass and publication
has been explicitly approved. Do not forward router ports or expose the database,
backend or Docker management socket.

A portfolio demo should avoid collecting real personal or financial data and
must be clearly marked as simulated. WebAuthn credentials enrolled for localhost
are not transferable to another relying party ID.
