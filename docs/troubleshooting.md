# Troubleshooting

| Symptom | Cause / fix |
|---|---|
| "Access denied: not set up" | no user yet: run `./setup.sh` |
| setup exits "already has users" (exit 3) | by design; reset password with SQL or create users in the UI |
| page doesn't open from phone / other PC | UI listens on 127.0.0.1 by default: set `HTTP_BIND=0.0.0.0` (see [operations.md](operations.md#access-from-other-devices)) |
| blank page, console "Refused to execute inline script" | ingress built from another frontend: `docker compose build ingress && docker compose up -d` |
| 429 on login | nginx rate limit (10/min): wait a minute |
| "Market data disabled" banner | no Alpaca key: Settings → API keys (admin) |
| scanner empty before the open | normal with few movers; check `/api/system/status` for errors |
| float shows SEC/"—" | no FMP key, or symbol unknown: add FMP key |
| a news source shows an error | News → Sources: last error; transient network errors recover by themselves |
| AI: "paused … invalid key" | wrong/expired key or no credit: Profile → AI → Test |
| AI: "daily limit reached" | raise the limit or wait for 00:00 UTC |
| AI: Gemini "HTTP 503 … high demand" | Google drops free-tier requests when busy, between normal answers. The app retries twice (3 s, 8 s), then pauses 1 min; a second service covers the gaps |
| AI: a service "quota of 0 … used up" until next month | fixed in V14: a reported limit of 0 (Brave credit plans) means no request quota, not used up |
| Local AI unreachable | server must listen on the host (Ollama: `OLLAMA_HOST=0.0.0.0`); URL `http://host.docker.internal:11434/v1` |
| Comprehend: "not authorized" | IAM user needs `comprehend:DetectSentiment`; check region |
| amounts in USD with a warning | ECB rates unreachable; retries hourly |
| IBKR "not authenticated" | **Log in to IBKR** next to the broker switch (each stop of your gateway, and IBKR daily, end the session) |
| "IBKR gateway starting…" never ends | `docker compose logs gateway-manager`; image missing → `docker compose build ibkr-gateway`; `docker ps --filter label=momentumdesk.gateway` |
| login port says "Open the IBKR login from MomentumDesk" | the link is one-time and valid 60 s, the cookie 2 h: click **Log in to IBKR** again |
| signed out with "Sign in again to unlock your broker keys" | expected after sign-out elsewhere, no open window for `SESSION_IDLE_GRACE`, or a backend restart (keys live only in memory) |
| red "Your broker API keys were deleted" | an administrator reset your password; keys are protected by your password and cannot be recovered: enter them again under Profile → Broker connections |
| backend restarts, Flyway checksum error | an applied migration was edited: restore it and add a new `V7__…` instead |
| keys "cannot be decrypted" / "unknown key" | the master key changed: restore `secrets/credentials_key`, or set the old one as `CREDENTIALS_KEY_PREVIOUS_FILE` (operations.md → Rotating the master key), or re-enter keys |
| backend: "No credentials key" | `secrets/credentials_key` missing: run `./setup.sh` (it moves an old `CREDENTIALS_KEY` from `.env`) or restore it from the backup |
| everyone logged out | `JWT_SECRET` changed (or token expired after 12 h) |

Logs: `docker compose logs -f backend` (or `ingress`, `db`).
