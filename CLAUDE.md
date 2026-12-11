# orders-domain

Plataforma de encomendas e pagamentos para aprendizagem (Rust → Java/Spring). As instruções de como
trabalhar com o Paulo estão no `claude.local.md`; este ficheiro só tem factos do repositório.

## Arquitetura

- `orders-service` (:8080): auth (JWT), produtos, encomendas, cache de leitura em Redis.
- `payments-service` (:8081): pagamentos com Idempotency-Key em Redis e uma `orders_view` local.
- Cada serviço tem o seu Postgres 16 e migrações Flyway em `src/main/resources/db/migration/`.
- Fluxo de um pedido: HTTP → Controller → Service → Repository → BD. As regras de transição ficam
  no domínio (`Order.cancel()`, `Order.markPaid()`), não no controller.
- Entre serviços só há eventos Kafka, com outbox (o evento é gravado na mesma transação e um relay
  publica-o) e inbox (`processed_events` para deduplicar). Tópico `orders`: `order.created.v1`,
  `order.cancelled.v1`. Tópico `payments`: `payment.succeeded.v1`, `payment.failed.v1`,
  `payment.orphaned.v1`. Falhas permanentes vão para `<tópico>-dlt`.
- Pacotes por módulo (`order/`, `product/`, `user/`, `payment/`, `order_view/`), cada um com
  `controller`, `service`, `domain`, `repository`, `dto`, `listener`, conforme precisa. `inbox/` e
  `outbox/` são infraestrutura e não conhecem o domínio.

## Comandos

- `make ci`: build, lint e testes, os mesmos passos do CI.
- `make lint`: Spotless e Checkstyle. `make format`: aplica o Spotless.
- `make test`: todos os testes. Precisa de Docker (OrbStack), por causa do Testcontainers.
- `make run`: Compose (Postgres, Redis, Kafka, Kafka UI) e os dois serviços. `make run-orders` ou
  `make run-payments` para um só. `make stop` para os parar.
- Um teste: `./gradlew :orders-service:test --tests '*OrderControllerTest'`.
- CI (`.github/workflows/ci.yml`): um job por serviço com `./gradlew :<serviço>:build`, em cada
  push e PR para o `main`. Os commits vão direto para o `main`, com a skill `pre-commit` antes.

## Convenções

- Java 21, Spring Boot 4.1.2, Palantir Java Format (Spotless), Checkstyle com `maxWarnings = 0`.
- Sem comentários no código, nos testes nem na configuração.
- DTOs são `record`. Exceções de domínio são mapeadas no `@RestControllerAdvice` para `ProblemDetail`.
- Testes: domínio sem Spring, services com Mockito, HTTP → BD com MockMvc e Testcontainers. Nomes
  `metodo_condicao_resultado`, AssertJ, `jsonPath` nos testes de integração, dinheiro com
  `isEqualByComparingTo`. Nunca só o happy path: erros, input inválido, limites, dono, transições
  proibidas, repetição, concorrência e eventos. O detalhe está na skill `write-tests`.

## Regras críticas

- Nunca editar uma migração Flyway já versionada: cria uma `V<n+1>__...sql` nova. Imposto por hook
  em `.claude/settings.json`.
- Commit e push são feitos pelo Paulo. Propõe os comandos, não os corras. Imposto por `deny` e por
  hook em `.claude/settings.json`.

## Onde estão as coisas

- `plan.md`: milestones, tasks e lista fechada de cada milestone (local, no `.gitignore`).
- `decisoes.md`: decisões e conceitos explicados (local, no `.gitignore`).
- `.claude/session-log.md`: registo de sessões (local, no `.gitignore`).
- `.claude/skills/`, `.claude/agents/reviewer.md` e `.claude/hooks/`.

## No fim de uma tarefa

Se a tarefa alterou ficheiros, propõe correr a skill `log-session`.
