# Development

Locally the backend needs JDK 25 and Maven 3.9+ (`mvn`); the Docker build downloads Maven itself (pinned version and
SHA-512 in `backend/Dockerfile`), so the repository has no Maven wrapper.

## Local loop (without the native build)

```sh
docker compose up -d db                                   # database only
cd backend && DB_URL=jdbc:postgresql://localhost:5432/momentum DB_PASSWORD=… JWT_SECRET=… \
  CREDENTIALS_KEY_FILE=../secrets/credentials_key mvn mn:run   # IBKR per-user gateways stay off (no manager URL)
cd frontend && npm install && npm run dev                 # http://localhost:5173, proxies /api and /ws to :8080
./run-jvm.sh                                              # or: whole stack with the JVM backend, in the foreground
```

The db container does not publish 5432; for this loop add `ports: ["127.0.0.1:5432:5432"]` to `db` in a
`docker-compose.override.yml` (not committed).

| Check | Command |
|---|---|
| backend tests | `cd backend && mvn test` |
| frontend types | `cd frontend && npm run check` |
| release images | `docker compose build` or `docker build -t momentumdesk-backend:native backend` (native image, several minutes) |
| test images (faster) | `BACKEND_BUILD=jvm docker compose build` or `docker build --target jvm -t momentumdesk-backend:jvm backend` |

**Test against a throwaway stack, never your real data:**

```sh
HTTP_PORT=8099 docker compose -p mdtest up -d             # separate project → separate volume
HTTP_PORT=8099 docker compose -p mdtest run --rm -T --no-deps backend setup < answers
HTTP_PORT=8099 docker compose -p mdtest down -v           # removes only mdtest's volume
```

## Adding a news source

1. Create `news/source/XyzAdapter.java` implementing `NewsAdapter` (or extend `RssAdapter` for RSS/Atom:
   give URLs, interval and optionally `enrichLimit` to open release pages for tickers/text).
2. Annotate with `@Singleton`. `NewsService` picks up every `NewsAdapter` bean; the Sources panel shows it
   automatically.
3. Return `Draft`s with **http(s) URLs** (others are dropped) and US tickers; `NewsService` dedupes and validates.
4. Use `NewsHttp` (neutral User-Agent, gzip, timeouts). If the site turns automated readers away, don't work
   around it; leave it out and note why in [news-and-ai.md](news-and-ai.md).
5. Add a parsing test with a saved sample in `AdaptersTest`.

## Adding an AI provider

1. Add a value to `AiProvider` (label, default model, flags such as key required / AWS credentials).
2. Implement `RatingClient.complete(Config, system, user)` returning the model's JSON text, or override
   `answer(Config, NewsItem)` for non-LLM services (see `ComprehendRatingClient`). Throw `AiException` with a
   kind (AUTH, RATE_LIMIT, CONFIG, UNAVAILABLE, BAD_ANSWER, REFUSED) so backoff and messages work.
3. Make it a `@Singleton` whose `supports(provider)` returns true for the new value (`AiRatingService` picks the
   first matching `RatingClient` bean); add it to both setup scripts and `SetupCommand`.
4. The UI lists providers from `GET /api/ai/settings`; only special fields need `AiSettingsPanel.svelte` changes.

## Database changes

Add `backend/src/main/resources/db/migration/V7__what.sql` (next free number). **Never edit an applied
migration** (V1–V6 are applied on existing installs). Update the record (`@MappedEntity`), repository and
[data-model.md](data-model.md).

## Native image rules

* Every JSON type: `@Serdeable` (records). Request bodies with validation also `@Introspected`.
* No reflection, dynamic proxies or classpath scanning of your own; Micronaut generates it at compile time.
* New third-party library? Check it ships GraalVM metadata (`META-INF/native-image`). AWS SDK: use
  `url-connection-client`, exclude netty/apache clients.
* Test the native image, not only the JVM: some failures only show at runtime (missing metadata).

## Frontend rules

* Backend values are USD; convert only for display (`price`, `money`) and convert typed values back once (`toUsd`).
* Third-party URLs in `href`: always through `safeUrl()`.
* No `{@html}`, no inline `<script>`: the CSP allows only the build's own bootstrap script.
* Svelte 5 runes (`$state`, `$derived`, `$effect`); shared state in `*.svelte.ts` modules.
