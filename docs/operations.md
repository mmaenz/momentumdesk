# Operations

Everything runs in Docker Compose. Requirements: Docker with Compose v2 (Docker Desktop on macOS/Windows), about
6 GB free RAM for the native (release) build, a few GB of disk.

## Containers

| Service | Image | Purpose | Port |
|---|---|---|---|
| `db` | `postgres:16-alpine` | all persistent data (volume `pgdata`); recorded prices expire after the admin's expiry (default 100 h) | internal |
| `backend` | `momentumdesk-backend:native` or `:jvm` (`BACKEND_BUILD`) | Micronaut app compiled to a native binary (heap ≤ 160 MB), or the jar on a Temurin 25 JRE (`-Xmx192m`, `JAVA_OPTS`) | 8080, internal |
| `ingress` | built from `nginx/Dockerfile` | serves the Svelte UI, proxies `/api` and `/ws`, rate-limits login; HTTPS login page of each user's IBKR gateway | `HTTP_PORT` (4217), `IBKR_LOGIN_PORT` (4218, HTTPS) |
| `gateway-manager` | built from `docker/gateway-manager` | starts / stops one IBKR gateway container per signed-in user; the **only** service with the Docker socket | 8090, internal |
| `ibkr-gateway` | `momentumdesk-ibkr-gateway:latest` from `docker/ibkr-gateway` | image only (0 replicas); containers `momentumdesk-ibkr-<user id>` are created by the gateway manager | none |

Docker secrets (files in `secrets/`, folder mode 700, created by setup): `credentials_key` (master key) and
`gateway_manager_token` (backend ↔ gateway manager). They are mounted at `/run/secrets/…`, never passed as environment
variables (which `docker inspect` would show).

The backend can reach the Docker host as `host.docker.internal` (for a local AI server such as Ollama).

## First installation

```sh
./setup.sh          # macOS / Linux
setup.cmd           # Windows (runs setup.ps1)
```

The script:

1. creates `.env` from `.env.example` with random `POSTGRES_PASSWORD` and `JWT_SECRET` (an existing `.env` is kept),
   and `secrets/credentials_key` + `secrets/gateway_manager_token`. An older install's `CREDENTIALS_KEY` in `.env` is
   moved into `secrets/credentials_key` and blanked in `.env`,
2. asks for the web port (default 4217, checked to be free) and the administrator's name, login name, email and
   password (min. 12 characters),
3. asks for optional API keys: Alpaca key/secret (+ paper or live), FMP, Finnhub, the SEC contact email, an IBKR
   account ID,
4. asks which AI rates news: Claude, ChatGPT, Gemini, Grok, Qwen, OpenRouter, Hugging Face, Brave AI, a local OpenAI-compatible server, Amazon Comprehend,
   or none,
   plus its key / model / server URL / AWS region,
5. builds all images (the native release backend unless `.env` says `BACKEND_BUILD=jvm`), starts the database,
6. pipes the answers (base64, via stdin, never on a command line) into `momentum-desk setup` inside a one-off backend
   container, which creates the administrator and stores the keys encrypted (the administrator's Alpaca keys with
   their own password-protected key, see below),
7. starts the stack.

Until an administrator exists, the UI shows **Access denied** and the API refuses login and registration. Running the
script again on an instance that has users opens a menu (user management or web port) instead. Setup exit codes: `0`
ok, `2` invalid input, `3` already set up.

## Users

Accounts can only be managed from the computer running the stack, never from the web app (there is no sign-up):

```sh
./setup.sh users      # macOS / Linux
setup.cmd users       # Windows
```

| Menu | What happens |
|---|---|
| 1 List users | login, email, role, created, name; marks users who still have to change their password |
| 2 Add user | asks login, name, email and whether it is an administrator; prints a random 24-character password once |
| 3 Reset password | new random password, printed once; all of the user's sessions end |
| 4 Change email | |
| 5 Delete user | after typing the login again; deletes the user with all their data. The last administrator can't be deleted |

Generated passwords use A-Z, a-z, 0-9 and `? ! - _ * =`, at least one of each. Hand them over securely. Users added
or reset here (administrators too) must set their own password (min. 12 characters, different from the initial one)
at the first sign-in; until then the app shows only the password form and the API answers everything else with 401.
The administrator created by the first setup chose their password already and is not asked.

Behind the menu, the script pipes base64 `key=value` lines into `momentum-desk users` in a one-off backend container
(exit codes `0` ok, `2` invalid input, `4` not found, `5` refused, e.g. last administrator).

## Start, stop, status

```sh
docker compose up -d                  # start (IBKR gateways start per user at sign-in)
docker compose stop                   # stop, keep data
docker compose down                   # remove containers, keep data (volume stays)
docker compose ps                     # health: backend checks GET /health every 30 s
docker compose logs -f backend        # logs; add --since 10m to limit
```

Logs are rotated by Docker: the backend at 10 MB, keeping the current file plus 4 gzip-compressed older ones
(about 50 MB uncompressed history, a few MB on disk); every other service at 5 MB × 2. `docker compose logs` reads
the compressed files too. Change it under `logging:` in `docker-compose.yml`.

The top bar of the UI shows the market session and connection state. `GET /api/system/status` (no login needed)
reports whether the instance is initialised, market-data status, stream connections and news-source errors.

## Updating

```sh
git pull                              # or copy the new code in
docker compose build                  # release (native) backend: several minutes
docker compose up -d
```

### Release and test builds

`backend/Dockerfile` has two targets; only the stages of the chosen one are built.

| Target / `BACKEND_BUILD` | Build | Runtime |
|---|---|---|
| `native` (default, release) | several minutes, ~6 GB RAM | starts instantly, less memory |
| `jvm` (test) | much faster | starts in a few seconds, more memory |

```sh
docker build -t momentumdesk-backend:native backend               # release, plain docker
docker build --target jvm -t momentumdesk-backend:jvm backend     # test, plain docker
BACKEND_BUILD=jvm docker compose up -d --build                    # test build and run through compose
```

A plain `docker compose up -d` afterwards switches back to the native image (the default). To run the test build
permanently, set `BACKEND_BUILD=jvm` in `.env`. Both images use the same database, so switching is safe.

Flyway applies new database migrations automatically when the backend starts. Migrations are forward-only; take a
backup before updating if your data matters.

## Backup and restore

Two things must be backed up together:

1. **The database** (users, settings, encrypted keys, journal, news, ratings):
   ```sh
   docker compose exec -T db pg_dump -U momentum momentum > backup-$(date +%F).sql
   ```
2. **`secrets/credentials_key`** (and `.env`). The master key encrypts the instance API keys, AI keys and every user's
   wrapped broker-key key. Without it nothing can be decrypted and all keys must be entered again. `JWT_SECRET`
   (in `.env`) only affects sign-in tokens; `gateway_manager_token` is regenerated by setup if missing.

Broker API keys additionally need the user's password (see [Broker keys](#broker-keys-and-passwords)): a backup alone,
even with the master key, does not reveal them.

Restore into a fresh instance:

```sh
cp .env.backup .env
mkdir -p secrets && chmod 700 secrets && cp credentials_key.backup secrets/credentials_key && chmod 644 secrets/credentials_key
docker compose up -d --wait db
docker compose exec -T db psql -U momentum momentum < backup-2026-12-03.sql
docker compose up -d
```

(If you changed `POSTGRES_USER` / `POSTGRES_DB` in `.env`, use those names instead of `momentum`.)

## Reset everything

```sh
docker compose down -v                # deletes the database volume: all users, keys, journal, news
./setup.sh
```

## Changing ports

* Browser port: `./setup.sh port` (or `./setup.sh port 4300`; Windows `setup.cmd port 4300`) checks that the port is free, writes `HTTP_PORT` to
  `.env` and restarts the web server. Default 4217. By hand: edit `HTTP_PORT` in `.env`, then `docker compose up -d`.
* Backend port 8080 is internal (not published). It appears in `application.yml` (`micronaut.server.port`), `nginx/nginx.conf`
  (upstream), both targets of `backend/Dockerfile` (`EXPOSE` + health check) and `frontend/vite.config.ts` (dev proxy). Change
  all of them together.

## Access from other devices

By default the UI is reachable **only from this computer** (`HTTP_BIND=127.0.0.1`). To use it from a phone or
another PC on your network, set `HTTP_BIND=0.0.0.0` in `.env` and run `docker compose up -d`. Traffic is then plain
HTTP: anyone on the same network can reach the sign-in page, and on an untrusted network can read passwords and
tokens. Do this only on a trusted home network, or put TLS in front (below).

## Security headers

nginx sends a Content-Security-Policy on every response: scripts only from the app itself plus the one inline
bootstrap script of the current build (allowed by its SHA-256 hash, computed during the image build by
`nginx/csp-hash.mjs`), connections only to the same origin, no framing. If the browser console shows "Refused to
execute inline script", the image was built from a different frontend than it serves: rebuild with
`docker compose build ingress`. The other headers (`X-Frame-Options`, `nosniff`, `Referrer-Policy`,
`Permissions-Policy`) are written to the same generated file, `security_headers.inc`.

## TLS / remote access

nginx listens on plain HTTP for the app. For anything beyond localhost, put a TLS-terminating reverse proxy in front
(Caddy, Traefik, a cloud load balancer) or add a `listen 443 ssl` server block to `nginx/nginx.conf`. The IBKR login
port (below) is always HTTPS. Never expose either port to the internet.

## IBKR gateways (one per user)

Every user with an IBKR connection gets their own Client Portal gateway container, `momentumdesk-ibkr-<user id>`, on
the Docker network `momentumdesk_ibkr`, without published ports. Nobody can use another user's IBKR session.

| Event | Gateway |
|---|---|
| sign-in, or opening the app with a valid session | started (a few seconds until it answers) |
| **Sign out** | stopped at once |
| last app window closed, or the network gone | stopped after `SESSION_IDLE_GRACE` (default 3 min, so reloads survive) |
| backend restart | running gateways are adopted; stopped if their user does not come back within the grace period |

Browsers do not reliably report a closed window, so the grace period is what stops gateways after closing the tab.
Each stop ends the IBKR session: the next start needs a new IBKR login (password + 2FA). An idle gateway uses about
100 MB of RAM (limit `IBKR_GATEWAY_MEMORY_MB`, default 384; heap 128 MB).

**Logging in to IBKR:** on the dashboard, next to the broker switch, **Log in to IBKR** opens
`https://<host>:4218/` in a new tab: the gateway's own IBKR login page, reached only through nginx. The app first
gets a one-time ticket (valid 60 s); `/_md/start` exchanges it for a signed, HttpOnly cookie (2 h), and nginx asks the
backend on every request which user's gateway the cookie belongs to. The page is HTTPS because the IBKR password is
typed there. By default the certificate is self-signed (accept it once); add the names you use in
`IBKR_LOGIN_HOSTS` before the first start, or put your own `cert.pem` / `key.pem` into the `ibkr-login-tls` volume:

```sh
docker compose cp mycert.pem ingress:/etc/nginx/ibkr-tls/cert.pem
docker compose cp mykey.pem ingress:/etc/nginx/ibkr-tls/key.pem
docker compose restart ingress
```

The backend pings running gateways every 55 s; IBKR still ends sessions daily.

**The gateway manager** (`docker/gateway-manager/manager.py`, Python standard library only) holds the Docker socket,
which is equivalent to root on the host. It therefore accepts only `start / stop / list gateway of user <number>`
with a bearer token, has no published port, runs read-only without capabilities, and creates containers only from
the fixed image with fixed limits (memory, PIDs, all capabilities dropped, `no-new-privileges`). Its log:
`docker compose logs gateway-manager`. Gateways: `docker ps --filter label=momentumdesk.gateway`.

Older setups (a single shared gateway at `IBKR_GATEWAY_URL`): leave `IBKR_GATEWAY_MANAGER_URL` empty in
`docker-compose.yml`. An administrator can still give a connection a custom gateway URL; that one is not managed.

## Broker keys and passwords

Broker API keys (Alpaca) are encrypted with a random key per user. That key is stored encrypted with a key derived
from the user's **password** (PBKDF2-HMAC-SHA256) and then with the master key. The server can therefore use a
user's broker keys only between their sign-in and sign-out / last window closing; a stolen database, backup or even
the whole server without the password does not reveal them. After a backend restart users sign in again to unlock
them (the app shows "Sign in again to unlock your broker keys").

* **Changing your own password** (Profile → Password, or the forced change): the key is re-encrypted with the new
  password; broker keys stay.
* **Password reset by an administrator** (`./setup.sh users` → Reset password): the old password is unknown, so the
  broker keys **cannot be kept and are deleted**. The script warns before the reset and lists how many connections
  lost their keys; the user sees a red notice on the password page and on every page until they confirm it, telling
  them to enter the keys again under Profile → Broker connections.

Instance API keys (market data, FMP, Finnhub) and AI keys use the master key only: the scanner and the automatic
news rating run while nobody is signed in.

## Rotating the master key

Every stored value names its key (`v2.<key id>.…`) and is bound to its row (AES-GCM associated data, e.g.
`broker:<user>:<account>:key`), so a value copied into another row or to another user does not decrypt.

1. `cp secrets/credentials_key secrets/credentials_key_previous` and write a new key:
   `openssl rand -base64 32 > secrets/credentials_key`
2. Mount the old one for one start: in `docker-compose.yml` add a secret `credentials_key_previous`
   (`file: ./secrets/credentials_key_previous`) to the backend and set
   `CREDENTIALS_KEY_PREVIOUS_FILE: /run/secrets/credentials_key_previous`.
3. `docker compose up -d backend`: at startup everything is re-encrypted with the new key (log: "Re-encrypted N
   stored secret(s)").
4. Remove the secret and the variable again and delete `secrets/credentials_key_previous`.

Values from before this format (no key id) are re-encrypted the same way automatically on the first start.
