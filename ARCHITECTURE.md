# Tomato Live — Architecture

## System Architecture

```mermaid
flowchart LR
    Client[Customer / Restaurant / Rider / Eval Client]
    API["Spring Boot REST API<br/>(JWT Auth + RateLimitFilter)"]
    OrderSvc["Order Service &<br/>State Machine"]
    PaySvc["Payment Webhook<br/>(HMAC-SHA256 + Replay Guard)"]
    LocSvc["Location Ingestion<br/>(5s Pings)"]
    LocStore[("LocationStore<br/>InMemory Spatial Grid<br/>or Redis GEO")]
    DB[("PostgreSQL / H2<br/>orders, order_events,<br/>rider_profiles, dispatch_offers,<br/>processed_webhook_events")]
    Queue[["Async DispatchQueue<br/>(Bounded + Dedup)"]]
    Worker["DispatchWorker Pool<br/>(4 background threads)"]
    Sweeper["Scheduled Sweepers<br/>(1s Offer Timeout / 5s Offline)"]
    Hub["TrackingHub (SSE)<br/>+ EtaService"]
    Support["AI Support Service<br/>(5 Grounded Tools + Ops Delays)"]

    Client --> API
    API --> OrderSvc
    API --> PaySvc
    API --> LocSvc
    API --> Support
    API --> Hub

    OrderSvc --> DB
    OrderSvc -- "afterCommit()" --> Queue
    OrderSvc -- "status event" --> Hub
    PaySvc --> DB
    PaySvc --> OrderSvc

    LocSvc --> LocStore
    LocSvc --> DB
    LocSvc -- "location + ETA event" --> Hub

    Queue --> Worker
    Worker --> LocStore
    Worker --> DB
    Worker -- "offer event" --> Hub

    Sweeper --> DB
    Sweeper --> LocStore
    Sweeper --> Queue

    Support --> DB
    Support --> LocStore
```

---

## Core Data Model

```mermaid
erDiagram
    USERS ||--o| RIDER_PROFILES : "has (when RIDER)"
    USERS ||--o{ ORDERS : "places / fulfills"
    ORDERS ||--o{ ORDER_EVENTS : "audit trail"
    ORDERS ||--o{ DISPATCH_OFFERS : "offered via"
    RIDER_PROFILES ||--o{ DISPATCH_OFFERS : "receives"
    ORDERS ||--o{ PROCESSED_WEBHOOK_EVENTS : "payment webhook"

    USERS {
        string id PK
        string email UK
        string name
        string password_hash
        string role
        double default_lat
        double default_lng
    }
    RIDER_PROFILES {
        string rider_id PK
        int capacity
        int active_orders
        boolean online
        timestamp last_ping_at
        double last_lat
        double last_lng
        long version
    }
    ORDERS {
        string id PK
        string customer_id FK
        string restaurant_id FK
        string rider_id FK
        string status
        string payment_status
        decimal total
        string idempotency_key
        string request_hash
        double pickup_lat
        double pickup_lng
        double dropoff_lat
        double dropoff_lng
        int eta_seconds
        double surge_multiplier
        boolean batched
        long version
    }
    DISPATCH_OFFERS {
        string id PK
        string order_id FK
        string rider_id FK
        string status
        double distance_km
        double surge_multiplier
        boolean batched
        int attempt_number
        timestamp expires_at
        long version
    }
    ORDER_EVENTS {
        long id PK
        string order_id FK
        string event_type
        string from_status
        string to_status
        string actor_id
        string note
        timestamp created_at
    }
    PROCESSED_WEBHOOK_EVENTS {
        string event_id PK
        string event_type
        string order_id
        string payload_hash
        timestamp processed_at
    }
```

Unique constraints and indexes:
- `orders(customer_id, idempotency_key)` UNIQUE — prevents duplicate orders under concurrent retries.
- `processed_webhook_events(event_id)` PK — prevents double-processing replayed payment webhooks.
- `dispatch_offers(rider_id, status, expires_at)` — fast pending offer lookup for riders.
- `dispatch_offers(status, expires_at)` — fast 1s timeout sweeper queries.

---

## Deep-Dive Design Decisions (Walkthrough Guide)

### 1. How double assignment and capacity overflow are prevented
- When an order transitions to `READY`, dispatch is enqueued strictly **after DB commit** (`TransactionSynchronizationManager.afterCommit`) into a deduplicated `BlockingQueue` drained by dedicated background `DispatchWorker` threads — never inside the HTTP request.
- When a rider accepts (`POST /api/riders/:id/offers/:offerId/accept`), the service acquires **pessimistic row locks (`SELECT ... FOR UPDATE`) in canonical order**:
  1. `orders` row
  2. `rider_profiles` row
  3. `dispatch_offers` row
- Consistent lock ordering guarantees **zero deadlocks** even under simultaneous opposing accepts.
- Inside that single transaction we verify: `offer.status == PENDING`, `!offer.isExpiredAt(now)`, `order.status == READY`, `order.rider_id == null`, and `rider.active_orders < rider.capacity`.
- Only then do we atomically mark the offer `ACCEPTED`, assign `order.rider_id`, increment `rider.active_orders`, and cancel all sibling `PENDING` offers for the order. `@Version` optimistic locking provides defense-in-depth.

### 2. What happens when a rider accepts after the 30-second timeout
- Two layers enforce the timeout:
  1. **Background sweeper (`DispatchTimeoutSweeper`)** runs every 1s, transitions expired `PENDING` offers to `EXPIRED`, records an `OFFER_EXPIRED` event, and re-enqueues the order for the next nearest rider.
  2. **Lazy check inside `acceptOffer`**: if the rider arrives in the sub-second window between `expires_at` and the next sweeper tick, `offer.isExpiredAt(now)` catches it. Using `TransactionTemplate`, we persist `offer.status = EXPIRED`, record an `OFFER_EXPIRED` event, and schedule re-dispatch `afterCommit()` **inside the same locked transaction** (avoiding any `REQUIRES_NEW` self-deadlock on PostgreSQL!), then throw `409 OFFER_EXPIRED` right after commit.

### 3. How location writes scale (50,000 orders/day, 5s pings)
- Location pings are abstracted behind `LocationStore`:
  - **Default (`REDIS_ENABLED=false`)**: `InMemoryGridLocationStore` uses a `ConcurrentHashMap` keyed by `riderId` (`O(1)` lock-free writes) plus a spatial grid index packed into `(cellLat, cellLng)` longs (~2.2 km cells). Radius queries inspect only overlapping grid cells instead of scanning all riders.
  - **Distributed (`REDIS_ENABLED=true`)**: `RedisGeoLocationStore` uses Redis `GEOADD`/`GEOSEARCH` plus per-rider heartbeat TTL keys so multiple app replicas share the same spatial index.
- Riders silent for >60 seconds are excluded lazily during dispatch reads AND evicted periodically every 5s by `RiderOfflineSweeper`.
- Note: On every ping, SSE updates fan out only to active orders assigned to that rider — zero unnecessary DB reads for idle riders.

### 4. Payment webhook security
- The controller reads the **exact raw request bytes** (never re-serialized JSON) so whitespace/key order cannot break HMAC-SHA256 verification.
- Computes `HMAC-SHA256(PAYMENT_WEBHOOK_SECRET, "<t>.<raw_body>")`, compares with `MessageDigest.isEqual` (constant-time), enforces `|now - t| <= 300s` replay window, and inserts `event.id` into `processed_webhook_events` to guarantee idempotency.

### 5. Grounded AI Support (never invents statuses)
- `POST /api/support/ask` executes 5 read-only tool calls (`get_order_status`, `get_rider_location_and_eta`, `get_dispatch_attempts`, `get_order_timeline`, `classify_delay_reason`) against live DB/location state.
- When `LLM_API_KEY` is configured, an OpenAI-compatible model synthesizes a concise answer strictly from those tool outputs, and the server validates the returned text actually contains the authoritative order status — otherwise it falls back to the deterministic grounded response builder.

---

## Trade-offs

| Area | Choice Made | Trade-off / Production Next Step |
|------|-------------|----------------------------------|
| Queue | Bounded in-memory `BlockingQueue` with dedup | Zero-ops & sub-millisecond locally; swap `DispatchQueue` bean for Redis Streams / Kafka / SQS for multi-replica durability across restarts. |
| SSE Gateway | In-process `CopyOnWriteArrayList<SseEmitter>` per order | Simple and low-latency for single deployable; add Redis Pub/Sub fan-out to broadcast across horizontally scaled API pods. |
| Database | H2 (`MODE=PostgreSQL`) default + PostgreSQL profile | Instant local startup and fast CI tests; use PostgreSQL (`application-prod.yml`) in production for durability and true multi-process row locking. |
| Location Store | Grid index default + optional Redis GEO | Fast zero-dependency eval mode; enable `REDIS_ENABLED=true` for multi-instance fleets and PostGIS if complex polygon/road-graph queries are needed. |
| Rate Limiter | Fixed-window in-memory buckets | Zero external dependency and low overhead; replace with Redis sliding-window Lua script when running behind multiple replicas. |
