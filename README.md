# ShadowGate

**Production ML Inference Gateway & Shadow-Deployment Router** built with **Java 25 LTS**, **Spring Boot 4.2.1**, **Apache Kafka (KRaft)**, **Redis**, **PostgreSQL**, **Resilience4j**, and **Prometheus**.

ShadowGate serves 100% of live user traffic from a proven primary model (**v1**) while asynchronously mirroring a configurable fraction (0–100%) of requests to a candidate model (**v2**) over Kafka. Candidate predictions are never returned to users; they are persisted, compared against **v1** (latency, errors, agreement, PSI output drift), joined with delayed ground-truth feedback, and evaluated by an automated promotion gate (`PROMOTE_READY` / `INSUFFICIENT_DATA` / `REJECT`).

---

## Architecture

```mermaid
flowchart LR
    C["Client / k6"] -->|"POST /v1/predict"| GW["Gateway (Spring Boot 4, Java 25, virtual threads)"]
    C -->|"POST /v1/feedback"| GW
    OP["Operator"] -->|"PUT /v1/admin/routing, promote/rollback, report"| GW

    GW <-->|"versioned cache, routing"| R[("Redis 7.4")]
    GW -->|"sync HTTP/1.1 (450ms timeout + CB)"| M1["Model v1"]
    GW -->|"bounded queue (non-blocking)"| K{{"Kafka 4.2.1 (KRaft)"}}
    GW -->|"feedback upsert, report SQL"| PG[("PostgreSQL 16")]

    K -->|"inference.audit.predictions"| AC["Audit Batch Consumer (worker)"]
    K -->|"inference.shadow.requests"| SW["Shadow Evaluator (worker)"]
    SW -->|"HTTP/1.1 + Bulkhead + CB (500ms timeout)"| M2["Model v2"]
    SW -->|"poison pills / infra failures"| DLQ{{"inference.shadow.dlq"}}
    AC -->|"ON CONFLICT DO NOTHING"| PG
    SW -->|"ON CONFLICT DO NOTHING"| PG

    P["Prometheus"] -->|"scrape /actuator/prometheus"| GW
    P -->|"scrape"| SW
```

### Repository Modules
- **`shadowgate-common`** — shared event records, model contracts, type-safe `FeatureCanonicalizer` (SHA-256), and pure evaluation math (`DivergenceCalculator`, `PsiCalculator`, `ClassificationMetrics`).
- **`shadowgate-gateway`** — latency-critical inference hot path, Redis cache (fail-open), `RoutingConfigStore`, bounded `EventPublisher`, `FeedbackController`, `AdminController` (atomic Redis Lua with `HDEL`), and `ReportController` / `PromotionGate`.
- **`shadowgate-worker`** — Flyway schema owner (`V1__init.sql`), `KafkaAdmin` `NewTopic` beans, batch audit consumer (`sg-audit`), shadow evaluator (`sg-shadow`, `concurrency=3`), Resilience4j Bulkhead → CircuitBreaker, and DLQ error handler.
- **`model-stub`** — lightweight FastAPI model stub (`--workers 1`) with `/health`, `/predict`, and `/admin/chaos` for reproducible fault injection.
- **`infra`** — `docker-compose.yml` (all 8 services with memory caps for 8 GB laptops), `prometheus/prometheus.yml`, `.env.example`.
- **`loadtest`** — k6 scripts (`01_shadow_overhead.js`, `02_chaos_blast_radius.js`, `03_cache_acceleration.js`) and committed JSON summaries under `loadtest/results/`.

---

## Core Invariants
| # | Invariant | How It's Enforced |
|---|---|---|
| **I1** | **Zero blast radius** | Separate `gateway` / `worker` processes; `/v1/predict` never calls `v2`, Postgres, or blocking `KafkaProducer.send()` (uses bounded `ArrayBlockingQueue(10_000)`). |
| **I2** | **Two-tier evaluation** | Online (label-free) metrics compute immediately; ground-truth metrics join on paired `request_id`s above `min_labels`. |
| **I3** | **Strict idempotency** | Client `X-Request-Id` UUIDs + `ON CONFLICT DO NOTHING` in Postgres + pre-check dedupe before calling `v2`. |
| **I4** | **Zero-downtime control plane** | Routing updates, promote, and rollback execute atomically via Redis Lua (`HDEL` for null fields) without restarts. |
| **I5** | **Measurements are data** | `v2` timeouts/500s are recorded as `TIMEOUT`/`ERROR` and never retried. Only infrastructure failures use retries/DLQ. |

---

## Quickstart

```powershell
# 1. Start the full 8-container stack
docker compose -f infra/docker-compose.yml up -d --build

# 2. Check health
curl.exe http://localhost:8080/actuator/health
curl.exe http://localhost:8082/actuator/health

# 3. Enable 100% shadow sampling to v2 (default key: dev-admin-key)
curl.exe -X PUT http://localhost:8080/v1/admin/routing `
  -H "Content-Type: application/json" `
  -H "X-Admin-Key: dev-admin-key" `
  -d '{"shadowVersion":"v2","shadowEnabled":true,"sampleRate":1.0}'

# 4. Send a prediction
curl.exe -i -X POST http://localhost:8080/v1/predict `
  -H "Content-Type: application/json" `
  -d '{"features":{"age":42,"income":55000,"segment":"retail","tenure_months":18}}'

# 5. View evaluation report & promotion verdict
curl.exe "http://localhost:8080/v1/admin/shadow/v2/report?window=PT1H" `
  -H "X-Admin-Key: dev-admin-key" | jq .
```

> Copy `infra/.env.example` to `infra/.env` to customize `PG_USER`, `PG_PASSWORD`, and `SHADOWGATE_ADMIN_KEY`.

---

## Verified Benchmark Results

Measured in Benchmark Mode on a single Windows laptop (8 GB RAM, 4 CPUs / 4 GB WSL2 cap) with `k6 v2.4.0` and native WSL2 ext4 volumes. Full details in [results.md](./results.md).

| Benchmark | Requests | Error Rate | Med | p(95) | **p(99)** | Audit 1:1 |
|---|---|---|---|---|---|---|
| **1A. Baseline** (`sampleRate=0.0`, 30s) | `993` (`33.08 RPS`) | **`0.00%`** | `29.46ms` | `39.51ms` | **`49.59ms`** | — |
| **1B. Shadowed** (`sampleRate=1.0`, 60s, cold Redis) | `2,206` (`36.76 RPS`) | **`0.00%`** | `26.78ms` | `33.33ms` | **`37.61ms`** | **`2,206 / 2,206`** |
| **2. Chaos** (3m, 20 RPS, 2s+80% 500s on `v2`) | `3,603` (`20.01 RPS`) | **`0.00%`** | `26.23ms` | `31.79ms` | **`36.32ms`** | **`3,601 / 3,601`** |
| **3. Cache** (30s, **`70.76%` hit rate**) | `2,897` (`96.56 RPS`) | **`0.00%`** | **`3.20ms`** | `30.61ms` | **`35.15ms`** | — |

- **Gateway overhead (`shadowgate_gateway_overhead_seconds`, 11,644 live requests):** **`1.09 ms` avg**, **`8.56 ms` max** (goal: `< 10 ms` p99).
- **Chaos verdict:** During injected 2s delay + 80% 500s on `model-v2`, `shadow_evaluations` recorded `845 EXPIRED`, `663 SUCCESS`, `526 CIRCUIT_OPEN`, and `22 TIMEOUT` (`ERROR_RATE: 3.2%`, `CIRCUIT_HEALTH: 25.6%` post-run; `35.7%` / `53.8%` at the mid-chaos snapshot), automatically flipping the promotion gate to **`REJECT`** while serving **`0.00%` client errors**.
- **Cache acceleration:** At **`70.76%` hit rate** (`2,050` hits / `847` misses via Prometheus), throughput jumped **`2.92×`**, median latency dropped **`-89.1%`**, and `p(99)` dropped **`-29.1%`**.

> *Caveat:* All containers, k6, and JVMs share one laptop. Treat throughput and latency numbers as relative comparisons on the same hardware.

---

## Documentation
- [SHADOWGATE_ARCHITECTURE_AND_BUILD_PLAN.md](./SHADOWGATE_ARCHITECTURE_AND_BUILD_PLAN.md) — full v1.3 spec
- [results.md](./results.md) — detailed verified benchmark & smoke-test results
- [docs/DECISIONS.md](./docs/DECISIONS.md) — architecture decision log (D1–D11)
- [progress.md](./progress.md) — development log
