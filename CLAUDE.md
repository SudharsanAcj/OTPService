# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build & Run Commands

This is a **Java 21 / Spring Boot 3.x Maven project**. Start Docker dependencies first:

```bash
# Start local Postgres + Memcached via Docker
docker-compose up -d

# Build
mvn clean package

# Run locally (Postgres + Memcached from docker-compose)
mvn spring-boot:run -Dspring-boot.run.arguments="--spring.profiles.active=local"

# Run on GCP profile (AlloyDB)
mvn spring-boot:run -Dspring-boot.run.arguments="--spring.profiles.active=gcp"

# Run all tests
mvn test

# Run a single test class
mvn test -Dtest=OtpServiceTest

# Run a single test method
mvn test -Dtest=OtpServiceTest#shouldVerifyOtpSuccessfully

# Build Docker image
mvn spring-boot:build-image
```

## Architecture Overview

### Service Purpose
Multi-tenant OTP (One-Time Password) microservice. Multiple internal apps ("tenants") share one deployment, each identified by a hashed API key. Every tenant gets isolated cache keys, DB records, rate limits, and analytics.

### Dual-Write Storage Model
The core architectural pattern is **Memcached (hot cache) + Postgres/AlloyDB (source of truth)**:
- On `/send`: write OTP hash to Memcached (TTL 5 min) AND insert into `otp_requests` + `otp_events` tables.
- On `/verify`: check Memcached first (fast path); on cache miss, fall back to DB query; plain OTP is never stored anywhere — only SHA-256 hashes.
- A `@Scheduled` sweeper (`ExpirySweeperService`) runs every 60s to mark expired ACTIVE records in DB, since Memcached has no expiry callbacks.

### Request Flow
1. `ApiKeyFilter` hashes the `X-API-Key` header (SHA-256), looks up `tenants` table (cached 5 min), and injects `tenant_id` into `TenantContext` (ThreadLocal).
2. `RateLimitFilter` checks per-tenant/per-identifier/per-IP counters in Memcached using CAS.
3. `OtpController` → `OtpService` (core logic) → `OtpCacheRepository` (Memcached) + JPA repositories (Postgres).
4. `NotificationClient` calls the internal notification REST API with `template_id` + variables. OTP service does **not** render templates.

### Key Design Decisions
- **CAS (Check-And-Set)** on all Memcached writes to prevent race conditions on rate counters and attempt tracking.
- **Constant-time comparison** (`MessageDigest.isEqual()`) for OTP hash verification to prevent timing attacks.
- Identifier PII (phone/email) is **never stored** — only SHA-256 of the identifier is persisted.
- `otp_requests` and `otp_events` tables are **partitioned monthly** by `created_at`.

### Module Layout (to be created)

```
otp-service/
├── src/main/java/com/org/otp/
│   ├── config/          # MemcachedConfig, SecurityConfig, DataSourceConfig
│   ├── controller/      # OtpController, AnalyticsController
│   ├── service/         # OtpService, OtpGenerator, HmacService, NotificationClient,
│   │                    #   TenantService, ExpirySweeperService, AnalyticsService
│   ├── repository/      # OtpCacheRepository (Memcached), OtpRequestRepository,
│   │                    #   OtpEventRepository, TenantRepository (JPA)
│   ├── model/
│   │   ├── dto/         # Request/response DTOs
│   │   ├── entity/      # OtpRequest, OtpEvent, Tenant
│   │   └── enums/       # Channel (SMS/EMAIL/VOICE), EventType, OtpStatus
│   ├── security/        # ApiKeyFilter, TenantContext, RateLimitFilter
│   └── exception/       # OtpException hierarchy, GlobalExceptionHandler
└── src/main/resources/
    ├── application.yml           # Shared config
    ├── application-local.yml     # Postgres local dev
    ├── application-gcp.yml       # AlloyDB + IAM auth
    └── db/migration/             # Flyway migrations
```

### Memcached Key Patterns
| Key | Purpose |
|-----|---------|
| `otp:{tenant_id}:{identifier}` | OTP record (JSON, TTL = expiry_seconds) |
| `rate:send:{tenant_id}:{identifier}` | Send rate counter (TTL = 1h) |
| `rate:send:ip:{tenant_id}:{ip}` | Per-IP send counter (TTL = 1h) |
| `rate:verify:{tenant_id}:{identifier}` | Verify rate counter (TTL = 15m) |
| `lock:{tenant_id}:{identifier}` | Lockout flag after max failures (TTL = 15m) |
| `tenant:config:{api_key_hash}` | Cached tenant config (TTL = 5m) |

### Database Tables
- **`tenants`** — tenant registration with per-tenant OTP config (length, TTL, rate limits, API key hash).
- **`otp_requests`** — one row per OTP lifecycle; tracks status (`ACTIVE`/`VERIFIED`/`EXPIRED`/`LOCKED`), attempt counts, resend counts.
- **`otp_events`** — append-only audit log; one row per event (`OTP_SENT`, `OTP_VERIFIED`, `OTP_FAILED`, `OTP_EXPIRED`, `OTP_RESENT`, `OTP_LOCKED`, `RATE_LIMITED`); source of truth for analytics.

### API Endpoints
| Method | Path | Description |
|--------|------|-------------|
| POST | `/api/v1/otp/send` | Generate and send OTP |
| POST | `/api/v1/otp/verify` | Verify user-submitted OTP (single-use) |
| POST | `/api/v1/otp/resend` | Resend same OTP, optional channel override |
| GET | `/api/v1/otp/status/{requestId}` | Check delivery + lifecycle status |
| GET | `/api/v1/analytics/summary` | Aggregated metrics per tenant |
| GET | `/api/v1/analytics/events` | Raw event query with filters |
| GET | `/api/v1/health` | Actuator health check |

All requests require `X-API-Key` header. `tenant_id` is always derived server-side — never accepted from the client.

### Key Dependencies
- `spymemcached` or `xmemcached` — Memcached client with CAS support
- `flyway-core` — schema migrations
- `alloydb-jdbc-connector` — IAM-based AlloyDB auth (GCP profile only)
- `spring-cloud-gcp-starter-secretmanager` — Secret Manager for HMAC keys and credentials
- `libphonenumber` — E.164 phone validation
- `bucket4j-core` — in-process rate limiting fallback

### Deployment
- **Compute:** Cloud Run (min 1, max 10 instances, concurrency 80)
- **Cache:** Self-managed Memcached on GKE (3 nodes, mcrouter for consistent hashing)
- **DB:** AlloyDB primary + read replica; columnar engine for analytics queries
- **CI/CD:** Cloud Build — build → test → Flyway migrate → deploy on `main` push
- **Secrets:** Secret Manager (HMAC key rotated every 90 days)
- **Networking:** Cloud Run connects to Memcached and AlloyDB via VPC connector
