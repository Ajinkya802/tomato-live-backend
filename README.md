# Tomato Live — Order Dispatch & Live Tracking Backend

High-concurrency food delivery dispatch, live rider GPS tracking (SSE), HMAC-verified payment webhooks, and tool-grounded AI support backend built with **Java 17 & Spring Boot 3.5**.

---

## Features & Status

| Req | Feature | Status |
|-----|---------|--------|
| M1 | JWT Auth & RBAC (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`), Bean Validation, uniform error JSON | ✅ Done |
| M2 | Order finite state machine (`PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED` + cancel rules) & idempotent `POST /api/orders` | ✅ Done |
| M3 | High-frequency rider location store (in-memory spatial grid index + optional **Redis GEO**), 60s silent offline detection | ✅ Done |
| M4 | Async dispatch worker pool + bounded dedup queue, 30s offer timeout sweeper, pessimistic row-locked acceptance (zero double assignment) | ✅ Done |
| M5 | Realtime SSE tracking (`GET /api/orders/:id/track`) with snapshot, status, offer, location, heartbeat, and dynamic ETA | ✅ Done |
| M6 | Payment webhook (`POST /api/payments/webhook`) with raw-body HMAC-SHA256 verification, replay window, and event-id idempotency | ✅ Done |
| M7 | Grounded AI support (`POST /api/support/ask`) backed by 5 live tool calls + ops delay classification (`GET /api/ops/delays`) | ✅ Done |
| Docs | OpenAPI 3 / Swagger UI at `/docs` and JSON at `/v3/api-docs` | ✅ Done |
| G1 | Integration tests for parallel dispatch races, capacity limits, offer expiry, webhooks, offline riders, and AI grounding | ✅ Done |
| G2 | Load simulator (`scripts/simulator.py`) creating 100 moving riders and 200 orders | ✅ Done |
| Bonus | **2-order route batching**, **surge-aware dispatch/ETA**, **per-client rate limiting (429 + Retry-After)** | ✅ Done |

---

## Quick Start (Local)

### Prerequisites
- Java 17+ (tested on JDK 18 and JDK 25)
- Maven 3.9+ (or Docker)

### Run locally (zero external dependencies — H2 PostgreSQL mode + spatial grid index)
```bash
cp .env.example .env
# Edit .env with your secrets (never commit .env)
export PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test
export EVAL_ENABLED=true
export JWT_SECRET=replace-with-a-random-32-plus-character-secret

mvn spring-boot:run
```

Open:
- Landing & live SSE test panel: `http://localhost:8080/`
- Swagger UI: `http://localhost:8080/docs`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`
- Health check: `http://localhost:8080/api/health`

### Run with PostgreSQL + Redis (Docker Compose)
```bash
docker compose up --build
```

---

## Environment Variables (`.env.example`)

| Variable | Description | Default |
|----------|-------------|---------|
| `PORT` | HTTP server port | `8080` |
| `DATABASE_URL` | JDBC URL (PostgreSQL in prod) | `jdbc:h2:mem:tomato_live;MODE=PostgreSQL` |
| `DATABASE_USERNAME` / `DATABASE_PASSWORD` | DB credentials | `sa` / empty |
| `REDIS_ENABLED` | Switch location store to Redis GEO | `false` |
| `REDIS_HOST` / `REDIS_PORT` | Redis connection | `localhost` / `6379` |
| `JWT_SECRET` | HS256 signing secret (required in prod) | dev ephemeral default |
| `PAYMENT_WEBHOOK_SECRET` | HMAC-SHA256 secret (set to `whsec_aiopen_r2_test` on eval deployment) | *(empty — must be set)* |
| `PAYMENT_WEBHOOK_TOLERANCE_SECONDS` | Replay timestamp tolerance window | `300` |
| `EVAL_ENABLED` | Enable `POST /api/eval/actors` | `false` (set `true` on eval deployment) |
| `DISPATCH_RADIUS_KM` | Base dispatch search radius | `5.0` |
| `DISPATCH_OFFER_TIMEOUT_SECONDS` | Rider offer expiry window | `30` |
| `RIDER_OFFLINE_THRESHOLD_SECONDS` | Silent threshold before rider goes offline | `60` |
| `BATCHING_ENABLED` | Enable 2-order route batching bonus | `true` |
| `RATE_LIMIT_ENABLED` | Enable fixed-window rate limiter | `true` |
| `LLM_API_KEY` / `LLM_BASE_URL` / `LLM_MODEL` | Optional OpenAI-compatible LLM for `/api/support/ask` (falls back to deterministic tool engine when blank) | blank |
| `SEED_DEMO_USERS` | Seed demo accounts on startup | `true` |

---

## Demo Test Logins (when `SEED_DEMO_USERS=true`)

| Role | Email | Password |
|------|-------|----------|
| Customer | `customer@tomato.demo` | `DemoPass123!` |
| Restaurant | `restaurant@tomato.demo` | `DemoPass123!` |
| Rider | `rider@tomato.demo` | `DemoPass123!` |
| Admin | `admin@tomato.demo` | `DemoPass123!` |

> Demo accounts are strictly for local/sandbox evaluation; set `SEED_DEMO_USERS=false` in production.

---

## Required API Contract

| Method | Path | Purpose |
|--------|------|---------|
| `POST` | `/api/orders` | Create order (requires `Idempotency-Key` header). Returns `id`, `status`, `total`. |
| `GET` | `/api/orders/:id` | Fetch order details & live ETA. |
| `POST` | `/api/orders/:id/status` | Transition status (`PLACED→ACCEPTED→READY→PICKED_UP→DELIVERED` / `CANCELLED`). |
| `GET` | `/api/orders/:id/track` | SSE live stream (`snapshot`, `status`, `offer`, `location`, `heartbeat`). Supports `?token=<jwt>` for `EventSource`. |
| `POST` | `/api/riders/:id/location` | Ingest rider GPS ping (`lat`, `lng`, optional `heading`, `speed_kmh`). |
| `GET` | `/api/riders/:id/offers` | Returns `{"offers": [{"offer_id", "order_id", ...}]}`. |
| `POST` | `/api/riders/:id/offers/:offerId/accept` | Atomic row-locked offer acceptance. |
| `POST` | `/api/payments/webhook` | Raw-body HMAC-SHA256 verified webhook (`X-Signature: t=<unix>,v1=<hex>`). |
| `POST` | `/api/support/ask` | Grounded AI support + delay classification using real tool outputs. |
| `POST` | `/api/eval/actors` | Automated eval actor provisioning (gated by `EVAL_ENABLED=true`). |
| `GET` | `/docs` | OpenAPI / Swagger UI. |

---

## Running Tests & Simulator

```bash
# Run unit & concurrency integration tests
mvn test

# Run 100-rider / 200-order simulator against local or deployed server
python scripts/simulator.py --base-url http://localhost:8080 --webhook-secret whsec_aiopen_r2_test
```

---

## Deployment Notes

Spring Boot requires a long-running JVM process for the async dispatch worker threads, scheduled timeout sweepers, and persistent SSE connections (not suited for short-lived serverless functions).

- **Recommended free hosts**: **Render** (`render.yaml` included) or **Railway** (`railway.json` included) — both deploy directly from the included `Dockerfile`.
- Set these environment variables on your host:
  - `EVAL_ENABLED=true`
  - `PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test`
  - `JWT_SECRET=<generate a strong random 32+ char string>`
- If your submission form specifically asks for a **Vercel** link, you can deploy a thin static frontend pointing to your live Render/Railway Spring Boot URL, or provide the live backend URL directly if the form accepts any public HTTPS URL.

---

## AI Usage Log

- Used an AI coding assistant to accelerate scaffolding Spring Boot boilerplate, DTO records, OpenAPI annotations, Dockerfile/Compose templates, and JUnit concurrency test skeletons.
- All core design decisions (deterministic pessimistic lock order `Order -> RiderProfile -> DispatchOffer`, raw-body HMAC verification, single-transaction expired-offer commit via `TransactionTemplate`, spatial grid cell packing, post-commit dispatch enqueueing, and grounded support tool registry) were reviewed, verified against tests, and understood line by line.
