# MomentumDesk documentation

Self-hosted day-trading workstation for small-cap momentum stocks: scanners, news and filing catalysts with AI
ratings, realtime charts, bracket orders to Alpaca and Interactive Brokers, a trade journal and a tax export.

**Coming back after a while?** Read [Cheat sheet](#cheat-sheet) below, then [Architecture](architecture.md).
The [decision log](decisions.md) explains why things are built the way they are.

| Chapter | Read it when you want to… |
|---|---|
| [Operations](operations.md) | install, start, stop, update, back up, restore, reset, read logs |
| [Configuration](configuration.md) | know which setting lives where (`.env`, admin settings, per-user settings) |
| [Architecture](architecture.md) | understand the moving parts, packages, background jobs and realtime flow |
| [Diagrams](diagrams.md) | UML: containers, backend and frontend components, call sequences, recording states |
| [News sources & AI rating](news-and-ai.md) | know where catalysts come from and how ratings are produced |
| [Trading, journal & tax](trading-and-tax.md) | understand orders, brokers, the journal import and the tax report rules |
| [API reference](api.md) | call the REST API or the WebSocket |
| [Data model](data-model.md) | look at tables and migrations |
| [Development](development.md) | change code: dev loop, tests, adding a news source or AI provider, native-image rules |
| [Troubleshooting](troubleshooting.md) | fix something that is not working |
| [Decision log](decisions.md) | remember why something was done a certain way |

## Cheat sheet

```sh
# first install (asks for admin, API keys, AI provider; builds and starts everything)
./setup.sh                                   # Windows: setup.cmd

# daily use
docker compose up -d                         # start            → http://localhost:4217
docker ps --filter label=momentumdesk.gateway  # IBKR gateways of signed-in users (one per user)
docker compose stop                          # stop (keeps all data)
docker compose logs -f backend               # follow backend logs
docker compose ps                            # health of all containers

# after pulling / changing code
docker compose build && docker compose up -d # database migrations run automatically on start

# backup / restore (see operations.md)
docker compose exec -T db pg_dump -U momentum momentum > backup-$(date +%F).sql
cp .env .env.backup
cp secrets/credentials_key credentials_key.backup   # the master key: without it no stored key can be decrypted!

# DANGER: wipe everything (users, keys, journal, news) and start over
docker compose down -v && ./setup.sh
```

| Thing | Value |
|---|---|
| Web UI | http://localhost:4217 (`HTTP_PORT` in `.env`) |
| Backend (internal only) | port **8080** inside Docker, reached through nginx at `/api` and `/ws` |
| Dev frontend | http://localhost:5173 (`npm run dev`, proxies to `localhost:8080`) |
| IBKR login | https://localhost:4218 (`IBKR_LOGIN_PORT`), opened by **Log in to IBKR** on the dashboard; one gateway container per signed-in user |
| Database | PostgreSQL 16, volume `momentumdesk_pgdata`, user/db `momentum` |
| Secrets | `.env` (mode 600) and `secrets/` (mode 700: `credentials_key`, `gateway_manager_token`), created by `setup.sh`. **Back them up.** |
| Admin settings in the UI | user menu (click your name) → Settings: API keys, AI rotation, price recording, Discord · News → Sources |
| Per-user settings in the UI | user menu (click your name) → Profile: scanner criteria, trading, AI news rating, broker connections |

## Where things are in the repository

```
setup.sh, setup.ps1, setup.cmd   interactive first-time setup (creates .env and the administrator)
docker-compose.yml               db, backend (native), ingress (nginx + UI), gateway-manager, ibkr-gateway (image only)
.env.example                     template for .env
backend/                         Java 21 · Micronaut 5 · GraalVM native image
  src/main/java/dev/momentumdesk/<package>/   one package per feature (see architecture.md)
  src/main/resources/application.yml          all backend settings, most overridable by env vars
  src/main/resources/db/migration/            Flyway migrations V1…V12
  Dockerfile                                  targets native (release, default) / jvm (test, faster)
frontend/                        SvelteKit 2 · Svelte 5 SPA
  src/routes/                    pages: dashboard (/), trading, news, journal, profile, login, register
  src/lib/                       API client, WebSocket client, stores, components
nginx/                           ingress config and Dockerfile (builds the UI into the nginx image)
docker/ibkr-gateway/             IBKR Client Portal gateway image (one container per signed-in user)
docker/gateway-manager/          starts/stops the per-user gateways (only service with the Docker socket)
secrets/                         Docker secret files (not in git, not in images)
docs/                            this documentation
```
