# Architecture Decisions (DECISIONS.md)

| ID | Decision | Context | Consequence |
|---|---|---|---|
| D1 | Shadow via Kafka (async) | Need zero blast radius on v1 hot path | Async isolation + durable buffer |
| D2 | Separate `gateway` / `worker` processes | v2 slowness or DB writes must not steal gateway threads | Process-level isolation (I1) |
| D3 | Bounded in-memory publish queue, drop on full | Kafka `send()` can block on metadata/buffer | Never blocks `/v1/predict`; drops are metered |
| D4 | No FKs across async tables | Audit, shadow, and feedback arrive out of order | Logical `request_id` join key, indexed |
| D5 | v2 failures recorded, not retried | Retries bias error rate and overload failing v2 | Circuit breaker handles transient v2 failures (I5) |
| D6 | Versioned Redis cache keys | Promote must not require `KEYS`/`SCAN` flush | O(1) promote; old keys expire via TTL |
| D7 | Local routing snapshot + pub/sub + 2s poll | Avoid Redis hop per request | Hot path reads `AtomicReference` |
| D8 | Paired-sample evaluation | Compare v1 and v2 on identical `request_id`s | Fair apples-to-apples comparisons |
| D9 | Spring MVC + virtual threads | High concurrency for I/O-bound gateway | Simpler than WebFlux; JEP 491 avoids pinning |
| D10 | Plain JDBC (`JdbcClient`) + Flyway in worker | Explicit `ON CONFLICT` & analytics SQL | Single schema owner; no JPA overhead |
| D11 | Storage split: `C:\` SSD for runtime/perf, `D:\` for DB/logs | Laptop has SSD (`C:`) + secondary drive (`D:`) | Repo + JDK + k6 on `C:`; Postgres/Kafka/Prometheus/Grafana volumes on `D:\ShadowGate-data\` |
