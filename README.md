# orders-domain

An orders and payments platform, built in phases. The end goal is two services that talk through
events (`orders-service` and `payments-service`) and an AI assistant for the support team that
looks up the real state of the system and answers questions about store policies.

**Current state (phase 3 in progress):** the `orders-service`, an API where customers register, log
in with a JWT and create, read, list and cancel their own orders against a small product catalog.
Prices are always taken from the catalog on the server, never from the client. The
`payments-service` takes payments for those orders through a simulated provider, with safe retries
backed by Redis. The two services talk through Kafka events, published through a transactional
outbox: new and cancelled orders reach `payments-service`, and payment results reach
`orders-service`, which marks the order as paid. Both services expose metrics (HTTP requests,
Kafka consumers and producers, database connection pool) in Prometheus format, propagate traces
through Kafka and write logs as JSON tagged with the trace id. A third service, `assistant-service`,
has started: it validates the JWTs issued by `orders-service`, exposes health and metrics, and has
its own client for the Claude Messages API. Its endpoint and the tools it will use to read orders and
payments are not built yet.

**Stack:** Java 21, Spring Boot 4, Spring Data JPA (Hibernate), PostgreSQL 16, Redis 7, Apache
Kafka 4, Flyway, Micrometer, OpenTelemetry, Testcontainers, Gradle.

## Architecture

```mermaid
flowchart LR
    client([Client]) -->|HTTP + JWT| orders[orders-service :8080]
    client -->|HTTP + JWT| payments[payments-service :8081]
    client -->|HTTP + JWT| assistant[assistant-service :8082]
    orders --- pgo[(Postgres orders)]
    payments --- pgp[(Postgres payments)]
    orders --- redis[(Redis)]
    payments --- redis
    orders -->|outbox: orders topic| kafka{{Kafka}}
    kafka -->|order.created / order.cancelled| payments
    payments -->|outbox: payments topic| kafka
    kafka -->|payment.succeeded / payment.failed| orders
    lgtm[Grafana LGTM :3000] -.->|scrapes /actuator/prometheus| orders
    lgtm -.-> payments
    lgtm -.-> assistant
    orders -.->|OTLP traces| lgtm
    payments -.->|OTLP traces| lgtm
    assistant -.->|OTLP traces| lgtm
```

The services never call each other: every change of state crosses Kafka as an event, written to an
outbox table in the same transaction as the change and deduplicated on the other side by an inbox.
Each service owns its database; `payments-service` keeps its own copy of the orders it needs.

## Roadmap

| Phase | Scope | Status |
|-------|-------|--------|
| 1. Orders | `orders-service` + Postgres: orders, catalog, cancellation, consistent errors, CI | Done |
| 2. Production | JWT auth, `payments-service`, Kafka with the outbox pattern, Redis (idempotency, rate limiting, cache), observability | Done |
| 3. AI | Support assistant with tool use, RAG with pgvector, MCP server, evals in CI | In progress |
| 4. Launch | Deploy or recorded demo, documentation, architecture decision records | Planned |

Order lifecycle: `PENDING` → `CANCELLED` (phase 1) or `PENDING` → `PAID` (phase 2, after a
successful payment). A paid or cancelled order cannot change again.

## Running locally

Requirements: Java 21, Docker and OpenSSL.

```bash
cp .env.example .env   # then fill in the *_DB_USERNAME and *_DB_PASSWORD of both databases and ANTHROPIC_API_KEY

# RSA key pair that signs and verifies the JWTs; keys/ is ignored by git
mkdir -p keys
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out keys/private.pem
openssl pkey -in keys/private.pem -pubout -out keys/public.pem

make run               # Postgres, Redis and Kafka in Docker Compose; the three services on the host with Gradle
make up                # everything in Docker Compose, with the three services built into images
```

Both modes serve `orders-service` on `:8080`, `payments-service` on `:8081` and `assistant-service`
on `:8082`. `make run` is the everyday mode: code changes need only a restart, and a debugger
attaches directly. `make up` runs the system as it would be deployed, each service in its own
container. Each mode stops the other before
it starts.

Kafka UI runs on `localhost:8085`, to browse the `orders` and `payments` topics and their messages.

With `make up`, Grafana runs on `localhost:3000` (`grafana/otel-lgtm`, no login), with Prometheus
scraping the three services by their Compose names and Tempo receiving their traces over OTLP. With
`make run` there is no Grafana: the services run on the host, outside the Compose network.

The keys under each service's `src/test/resources/test-keys/` are used only by the tests.

Other targets:

| Command             | What it does                                            |
|---------------------|---------------------------------------------------------|
| `make run-orders`   | Starts the infrastructure and only `orders-service`     |
| `make run-payments` | Starts the infrastructure and only `payments-service`   |
| `make run-assistant`| Starts the infrastructure and only `assistant-service`  |
| `make test`         | Runs all tests (Postgres, Redis and Kafka via Testcontainers) |
| `make ci`           | Build, lint/format check and tests, same as CI          |
| `make lint`         | Only the lint/format check (Spotless, Checkstyle)       |
| `make format`       | Applies the code formatter (Spotless)                   |
| `make stop`         | Stops the services started by `make run`                |
| `make db-down`      | Stops all containers, keeps the data                    |
| `make db-reset`     | Stops all containers and **deletes** the local data     |

Health checks: `curl localhost:<port>/actuator/health` on `:8080`, `:8081` or `:8082`

Metrics: `curl localhost:<port>/actuator/prometheus` on `:8080`, `:8081` or `:8082`. These endpoints
are open without a token, as a Prometheus server would read them; the other actuator
endpoints are not exposed.

Logs: every line is a JSON object in the [ECS](https://www.elastic.co/guide/en/ecs/current/index.html)
format, with `log.level`, `service.name`, `traceId` and `spanId`. The trace context travels in the
Kafka message headers, so the log lines of the relay that publishes an event and of the listener in
the other service share the same `traceId`.

## API

The database is seeded with six products; the examples use `adagio` (`...0001`, 39.99) and
`frappe` (`...0004`, 39.90).

The same requests are in a [Bruno](https://www.usebruno.com) collection under `bruno/`, with the
`local` environment. Run `Login` first: it stores the token used by the other requests.

### Register a user

```bash
curl -X POST localhost:8080/auth/register \
  -H 'Content-Type: application/json' \
  -d '{ "email": "ana@example.com", "password": "change-me-123" }'
```

`201 Created` with `id`, `email` and `createdAt`. The email is stored in lowercase and the password
as a BCrypt hash, never returned. An email already registered returns `409`.

### Log in

```bash
curl -X POST localhost:8080/auth/login \
  -H 'Content-Type: application/json' \
  -d '{ "email": "ana@example.com", "password": "change-me-123" }'
```

`200 OK` with an `accessToken` (JWT signed with RS256, valid for 15 minutes). A wrong password or an
unknown email both return the same `401`.

Every `/orders` and `/payments` endpoint requires this token. The examples below read it from a variable:

```bash
export TOKEN=<accessToken from the login response>
```

### List products

```bash
curl localhost:8080/products
```

### Create an order

```bash
curl -i -X POST localhost:8080/orders \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{
        "items": [
          { "productId": "00000000-0000-0000-0000-000000000001", "quantity": 2 },
          { "productId": "00000000-0000-0000-0000-000000000004", "quantity": 1 }
        ]
      }'
```

`201 Created` with a `Location: /orders/{id}` header. The order belongs to the customer in the token,
starts as `PENDING` and the total (`119.88`) is calculated on the server.

### Get an order

```bash
curl -H "Authorization: Bearer $TOKEN" localhost:8080/orders/{id}
```

An order that belongs to another customer returns `404`.

### List your orders

```bash
curl -H "Authorization: Bearer $TOKEN" 'localhost:8080/orders?page=0&size=20'
```

Newest first. `size` is capped at 100. The response has `content`, `page`, `size`,
`totalElements` and `totalPages`.

### Cancel an order

```bash
curl -X POST -H "Authorization: Bearer $TOKEN" localhost:8080/orders/{id}/cancel
```

Only `PENDING` orders can be cancelled. Cancelling again returns `409`.

### Pay an order

Served by `payments-service` on `:8081`, with the same token.

```bash
curl -i -X POST localhost:8081/payments \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Idempotency-Key: checkout-7f3c9a10' \
  -H 'Content-Type: application/json' \
  -d '{ "orderId": "{id}" }'
```

`201 Created` with a `Location: /payments/{id}` header and `id`, `orderId`, `status` (`SUCCEEDED` or
`FAILED`), `amount` and `createdAt`. The amount is read on the server, never sent by the client. The
provider is simulated by `FakePaymentProvider`, which currently approves every payment.

A successful payment reaches `orders-service` as a `payment.succeeded` event, and the order becomes
`PAID` a moment later. A failed payment leaves the order `PENDING`, so it can be paid again.

`payments-service` reads orders from its own `orders_view` table, filled by the `order.created` and
`order.cancelled` events. A new order reaches it a moment after it is created; paying before that
returns `404`, and paying a cancelled order returns `409`. If the payment wins that race, the order
stays `CANCELLED` and the payment becomes `REFUND_NEEDED`.

`Idempotency-Key` is required (up to 255 characters) and is chosen by the client, once per payment
attempt. It is scoped to the customer in the token:

| The same key is sent again...           | Response                                    |
|-----------------------------------------|---------------------------------------------|
| After the first request finished        | The original response, without a new charge |
| While the first request is still running | `409`                                       |
| With a different `orderId`              | `422`                                       |

The stored response is kept for 24 hours. A request that fails, such as a `404`, frees the key so
it can be retried.

### List the payments of an order

```bash
curl -H "Authorization: Bearer $TOKEN" 'localhost:8081/payments?orderId={id}'
```

`200 OK` with every payment attempt of the order, oldest first, in the same shape as above. This is
how a customer tells an order still waiting for payment from one whose payment `FAILED`, since both
stay `PENDING`, and sees a `REFUND_NEEDED`. Another customer's order returns `[]`, the same as an
order with no payments, so the response does not reveal that it exists.

## Errors

Every error is a [ProblemDetail](https://www.rfc-editor.org/rfc/rfc9457) with `status`, `title`
and `instance`, plus the data needed to act on it:

```json
{ "status": 409, "title": "Order cannot be cancelled", "instance": "/orders/{id}/cancel",
  "orderId": "{id}", "currentStatus": "CANCELLED" }
```

| Status | When                                                                 |
|--------|----------------------------------------------------------------------|
| 400    | Invalid body or parameters, or a missing or invalid `Idempotency-Key`; validation errors include an `errors` list of `field` and `message` |
| 401    | Missing, invalid or expired token; invalid email or password         |
| 404    | Order not found, or it belongs to another customer (`orderId`)       |
| 409    | Order cannot be cancelled or paid in its current status, or was modified concurrently; email already registered; payment in progress or already made |
| 422    | The order references a product that does not exist (`productId`); `Idempotency-Key` already used for another order |
| 500    | Unexpected error; details are logged, never returned                 |

## Design decisions

- **Never trust the client.** An order request only carries `productId` and `quantity`, and prices
  come from the catalog, so nobody can set their own price. The customer is always the token's
  `sub`, never an id sent by the client, so a customer cannot read or change someone else's orders.
  Those orders return `404` rather than `403`, which would reveal that they exist.
- **JWT signed with RS256.** The private key signs and the public key only verifies, so
  `payments-service` validates tokens without being able to create them.
- **One database per service.** `payments-service` never reads the `orders-service` database. It
  keeps its own `orders_view`, so a schema change or an outage in one service does not break the
  other.
- **Idempotency in Redis, before the charge.** `SET NX` with a 60-second expiry reserves the key, so
  of two simultaneous requests only one reaches the provider. The reservation expires by itself if
  the app dies mid-charge, and the finished response replaces it for 24 hours. This runs outside the
  database transaction, so a response is only stored after the commit.
- **Postgres is the final guarantee.** A partial unique index allows one `SUCCEEDED` payment per
  order. If Redis is down, payments continue without a reservation and a duplicate is rejected by
  the index with `409`.
- **Transactional outbox.** Neither service calls Kafka inside a request. The event is saved to
  `outbox_events` in the same transaction as the order or payment, so either both are saved or
  neither is. A scheduled relay publishes pending rows, waits for Kafka's acknowledgement and only
  then marks them as published; a failed send is retried on the next run. The relay runs in its own
  trace, so a trace links the relay to the consumer but not to the original HTTP request.
- **One topic per service, keyed by order id.** Order events go to the `orders` topic and payment
  events to the `payments` topic, both with the order id as the key. All events of an order land in
  the same partition and are consumed in order: a `cancelled` is never applied before its `created`.
- **Idempotent consumers.** Delivery is at least once, so the same event can arrive twice. Each
  service records every `eventId` it consumes in its own `processed_events` table (the inbox) with
  `INSERT ... ON CONFLICT DO NOTHING`, in the same transaction as the change it applies; a duplicate
  inserts nothing and is skipped. A payment that arrives for an order that is no longer `PENDING` is
  recorded and ignored, so it never blocks the consumer.
- **Retries, then a dead letter topic.** An event that fails is retried twice with a short backoff
  (1 s, then 2 s), blocking its partition so the events of an order stay in order. If it still
  fails, or the failure is permanent (a missing field or invalid JSON), it is copied to
  `<topic>-dlt` and the consumer moves on, so nothing is lost and nothing gets stuck.
- **Flyway owns the schema.** Hibernate runs with `ddl-auto: validate`, so it checks the entities
  against the migrations instead of changing the database.
- **`Order` is the aggregate root.** Items are only added through `Order.addItem`, which keeps the
  total consistent, and status rules live in `Order.cancel()` and `Order.markPaid()`, not in the
  controller or the listener. `@Version` makes the second of two concurrent updates fail with `409`
  instead of silently overwriting the first.
- **No N+1 when reading an order.** Items are loaded in the same query with `@EntityGraph`, and
  entities are converted to DTOs inside the transaction (`open-in-view: false`).
- **Claude API over plain HTTP, not the SDK (phase 3).** The assistant calls the Messages API with
  Spring's `RestClient` and its own records. The official Java SDK is a good choice, and the right
  default for most projects: typed content blocks, retries on `429`/`529`, timeouts and typed
  errors come built in. It is left out here on purpose: this is a learning project, so it uses a
  client of its own, and writing the calls by hand shows the protocol as it is (content blocks,
  `stop_reason`, `tool_use` and `tool_result`, `usage`); it adds no dependency next to Spring
  Boot's own HTTP client and Jackson;
  and records that hold only the fields the project uses are easier to put behind an interface of
  its own. The cost is code the SDK would provide: the polymorphic JSON of content blocks, retries
  with backoff, and keeping the records in step with the API.

## Tests and CI

Unit tests cover the domain rules (`Order`) and the services with Mockito. Integration tests run
the full HTTP → database flow with MockMvc against a real Postgres started by Testcontainers, which
also starts a real Kafka and a real Redis for both services. Event tests send and read real Kafka
messages and wait for the result with Awaitility.

GitHub Actions runs build, lint/format (Spotless, Checkstyle) and tests on every push and pull
request.
