# orders-domain

Orders and payments platform built for learning (Rust → Java/Spring). How to work with Paulo is in
`claude.local.md`; this file only holds facts about the repository.

## Architecture

Three services. `orders-service` and `payments-service` only talk through Kafka; each has its own
Postgres 16 and Flyway migrations (`src/main/resources/db/migration/`).

- `orders-service` (:8080): auth (JWT), products, orders. Redis: read cache, login attempt limit.
- `payments-service` (:8081): payments, local `orders_view`. Redis: `Idempotency-Key`.
- `assistant-service` (:8082): LLM assistant (M3). JWT resource server; calls the Claude Messages API
  over HTTP (`ANTHROPIC_API_KEY`), without the SDK. No database, Redis or Kafka yet.
- All three expose `/actuator/health` and `/actuator/prometheus` without a JWT; other actuator endpoints
  are not exposed.
- `lgtm` (`grafana/otel-lgtm`, Grafana on :3000, `app` profile only): scrapes the three services by
  Compose name (`observability/prometheus.yaml`) and receives OTLP traces.

Request flow: HTTP → Controller → Service → Repository → DB. Transition rules live in the domain
(`Order.cancel()`), not in the controller.

Events are sent through an outbox and deduplicated by an inbox (`processed_events`):

- Topic `orders`: `order.created.v1`, `order.cancelled.v1`, `payment.orphaned.v1`.
- Topic `payments`: `payment.succeeded.v1`, `payment.failed.v1`.
- Permanent failures: `<topic>-dlt`.

Packages are split by module (`order/`, `product/`, `user/`, `payment/`, `order_view/`), then by
layer. `inbox/` and `outbox/` are infrastructure and know nothing about the domain. In
`assistant-service`, `llm/` holds the provider-neutral `LlmClient`; `anthropic/` implements it and its
DTOs never leave that package.

## Commands

- `make ci`: build, lint and tests, the same steps as CI.
- `make lint`: Spotless and Checkstyle. `make format`: applies Spotless.
- `make test`: all tests. Needs Docker (OrbStack), because of Testcontainers. `make test-orders`,
  `make test-payments` or `make test-assistant` for just one service.
- `make run`: Compose (Postgres, Redis, Kafka, Kafka UI) and the three services with `bootRun` on the host.
  `make run-orders`, `make run-payments` or `make run-assistant` for just one. `make stop` kills only their `java` processes.
- `make up`: everything in Compose; the services are built from `<service>/Dockerfile` under the
  `app` profile, together with `lgtm`. Each mode stops the other first. `make db-down` stops all containers.
- A single test: `./gradlew :orders-service:test --tests '*OrderControllerTest'`.
- CI (`.github/workflows/ci.yml`): one job per service with `./gradlew :<service>:build`, on every
  push and PR to `main`. Commits go straight to `main`, after the `pre-commit` skill.

## Conventions

- Java 21, Spring Boot 4.1.2, Palantir Java Format (Spotless), Checkstyle with `maxWarnings = 0`.
- No comments in code, tests or configuration.
- YAGNI: only code that the current task or a test uses. DRY is about rules, not lines: extract on the
  third repetition.
- DTOs are `record`s. Domain exceptions are mapped to `ProblemDetail` in the `@RestControllerAdvice`.
- Tests: domain without Spring, services with Mockito, HTTP → DB with MockMvc and Testcontainers,
  external API clients with `@RestClientTest` and `MockRestServiceServer`. Names follow `method_condition_result`, AssertJ, `jsonPath` in integration tests, money with
  `isEqualByComparingTo`. Never only the happy path: errors, invalid input, limits, ownership,
  forbidden transitions, repetition, concurrency and events. Details are in the `write-tests` skill.
- In all interactions and commit messages, be extremly concise and sacrifice grammar for the sake of concision.

## Critical rules

- Never edit a Flyway migration that is already versioned: create a new `V<n+1>__...sql`. Enforced
  by a hook in `.claude/settings.json`.
- Never do the commits and pushes. Propose the commands, do not run them. Enforced by `deny` and a
  hook in `.claude/settings.json`.

## Where things are

- `plan.md`: milestones, tasks and the closed list of each milestone (local, in `.gitignore`).
- `decisoes.md`: decisions and concepts explained (local, in `.gitignore`).
- `.claude/session-log.md`: session log (local, in `.gitignore`).
- `.claude/skills/`, `.claude/agents/reviewer.md` and `.claude/hooks/`.

## At the end of a task

If the task changed files, propose running the `log-session` skill. If it changed something
`README.md` or this file describes, run `update-readme` or `update-claude-md`.

## Plan

At the end of each plan give me a list of unresolved questions to answer if any. make the questions extremly concise. Sacrifice grammar for the sake of concision.