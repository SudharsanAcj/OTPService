# OTP Service — Architecture & API Specification

**Multi-Tenant · Memcached + Postgres/AlloyDB**

| | |
|---|---|
| **Status** | Draft — v2.0 |
| **Classification** | Internal / Confidential |
| **Platform** | Google Cloud (Cloud Run) |
| **Language** | Java 21 / Spring Boot 3.x |
| **Cache** | Memcached (self-managed on GKE) |
| **Database** | Postgres (local) / AlloyDB (GCP) |
| **Multi-Tenancy** | API key per tenant app |
| **Notification** | Internal REST API (with template engine) |

---

## Table of Contents

1. [Executive Summary](#1-executive-summary)
2. [Multi-Tenancy Model](#2-multi-tenancy-model)
3. [Data Architecture](#3-data-architecture)
4. [API Specification](#4-api-specification)
5. [Security Design](#5-security-design)
6. [Analytics Design](#6-analytics-design)
7. [Spring Boot Project Structure](#7-spring-boot-project-structure)
8. [GCP Deployment Architecture](#8-gcp-deployment-architecture)

---

## 1. Executive Summary

This document specifies a multi-tenant OTP (One-Time Password) service deployed on Google Cloud Platform. The service provides secure OTP generation, delivery, verification, and analytics for multiple internal applications (tenants), each identified by a unique API key.

Key architectural decisions in this version: Memcached (self-managed on GKE) replaces Redis as the hot cache layer for OTP lookups. Postgres (local development) / AlloyDB (GCP production) serves as the persistent system of record. Every OTP lifecycle event is written to the database in real-time, making the cache a performance optimization layer rather than the source of truth.

### 1.1 Key Capabilities

| Capability | Description |
|---|---|
| **Multi-Tenant Isolation** | Each consuming app registers as a tenant with its own API key, rate limits, OTP configuration, and analytics namespace. Tenant ID is embedded in all cache keys and DB records. |
| **OTP Generation** | Cryptographically secure OTP generation with configurable length (4–9 digits) and HMAC-based integrity. |
| **Dual-Write Storage** | OTP hash stored in Memcached (fast verification path) and Postgres/AlloyDB (durable audit trail). Cache miss falls back to DB automatically. |
| **Multi-Channel Delivery** | Dispatch via SMS, email, or voice through the existing notification REST API with template delegation. |
| **Secure Verification** | Constant-time hash comparison, brute-force protection, single-use enforcement, cache-miss DB fallback. |
| **Rate Limiting** | Per-tenant, per-identifier, and per-IP throttling with configurable thresholds per tenant. |
| **Real-Time Analytics** | Every event (send, verify, fail, expire, lock) written to Postgres/AlloyDB in real-time. BigQuery sync via Datastream for dashboards. |
| **Template Delegation** | Passes template_id and variables to notification service. No template engine in OTP service. |

---

## 2. Multi-Tenancy Model

The OTP service is designed to serve multiple internal applications (tenants) from a single deployment. Each tenant is isolated at the data level through tenant-scoped cache keys, database records, rate limits, and analytics.

### 2.1 Tenant Registration

Each tenant application is registered in the `tenants` table in Postgres/AlloyDB. Registration is performed by an admin via a management API or directly in the database.

#### Tenants Table Schema

| Column | Type | Description |
|---|---|---|
| `tenant_id` | UUID | Primary key, auto-generated |
| `app_name` | VARCHAR(100) | Human-readable app name (e.g. "PaymentsApp", "HRPortal") |
| `api_key_hash` | VARCHAR(64) | SHA-256 hash of the API key (plain key never stored) |
| `otp_length` | INTEGER | Default OTP length for this tenant (4–9, default 6) |
| `expiry_seconds` | INTEGER | Default OTP TTL for this tenant (60–600, default 300) |
| `max_attempts` | INTEGER | Max verification attempts before lockout (default 5) |
| `max_resends` | INTEGER | Max resends per OTP lifecycle (default 3) |
| `rate_limit_send` | INTEGER | Max sends per identifier per hour (default 5) |
| `rate_limit_send_ip` | INTEGER | Max sends per IP per hour (default 20) |
| `default_template_id` | VARCHAR(50) | Default notification template ID for this tenant |
| `is_active` | BOOLEAN | Tenant enabled/disabled flag |
| `created_at` | TIMESTAMP | Registration timestamp |
| `updated_at` | TIMESTAMP | Last config update |

### 2.2 Tenant Authentication Flow

1. Client includes `X-API-Key` header in every request.
2. API key filter computes SHA-256 of the key and looks up the tenant in a local cache (loaded from DB on startup, refreshed every 5 minutes).
3. If found and `is_active = true`, the `tenant_id` is injected into the request context (ThreadLocal / SecurityContext).
4. All downstream operations (cache keys, DB writes, rate limit counters) are scoped to this `tenant_id`.
5. If not found or inactive, return `401 Unauthorized` with error code `INVALID_API_KEY`.

### 2.3 Tenant Isolation Boundaries

| Boundary | Implementation |
|---|---|
| Cache keys | All Memcached keys prefixed with tenant_id: `otp:{tenant_id}:{identifier}` |
| Database records | Every table includes `tenant_id` column with index. Queries always filter by tenant. |
| Rate limits | Separate counters per tenant: `rate:send:{tenant_id}:{identifier}` |
| Analytics | Dashboard queries filterable by `tenant_id`. Each tenant sees only their data. |
| Configuration | OTP length, expiry, max attempts, rate limits all configurable per tenant. |

---

## 3. Data Architecture

The service uses a dual-write model: Memcached for fast OTP lookups during verification, and Postgres/AlloyDB as the persistent system of record. Every lifecycle event is written to the database in real-time.

### 3.1 Why Memcached + Postgres (Not Redis Alone)

| Concern | Memcached + Postgres | Redis Alone |
|---|---|---|
| Persistence | Postgres is fully durable. Cache loss is safe. | Requires AOF/RDB config for durability. Data loss on crash possible. |
| Expiry handling | Scheduled job sweeps DB. No missed expirations. | Keyspace notifications can be unreliable at scale. |
| Analytics | All events in SQL-queryable tables. JOIN with tenant data. | Requires separate analytics pipeline (Pub/Sub + BigQuery). |
| Multi-tenancy | Tenant table with FK constraints. Relational joins. | No relational model. Tenant isolation via key prefixes only. |
| Cost | Memcached is cheap (no persistence overhead). Postgres/AlloyDB already in stack. | Memorystore for Redis is more expensive than Memcached equivalent. |
| Trade-off | Slightly higher write latency (DB write on every event). | Lower latency but weaker durability guarantees. |

### 3.2 Memcached Key Schema

| Key Pattern | Type | Purpose |
|---|---|---|
| `otp:{tenant_id}:{identifier}` | JSON string | OTP record (hash, hmac, attempts, resends, channel, created_at) |
| `rate:send:{tenant_id}:{identifier}` | Counter string | Per-identifier send rate limit (TTL = 1 hour) |
| `rate:send:ip:{tenant_id}:{ip}` | Counter string | Per-IP send rate limit (TTL = 1 hour) |
| `rate:verify:{tenant_id}:{identifier}` | Counter string | Per-identifier verify rate limit (TTL = 15 min) |
| `lock:{tenant_id}:{identifier}` | Flag string | Lockout flag after max failed attempts (TTL = 15 min) |
| `tenant:config:{api_key_hash}` | JSON string | Cached tenant config (TTL = 300s, refreshed on miss) |

> **Note:** Memcached does not support atomic increment natively with TTL initialization in one call. Rate limit counters use a GET-then-ADD/SET pattern with CAS (Check-And-Set) to prevent race conditions. The counter value is a JSON string containing the count and window start time.

### 3.3 Memcached TTL Strategy

| Key | Default TTL | Behavior on Expiry |
|---|---|---|
| OTP record | 300s (5 min) | Evicted silently. DB scheduled job marks `status = EXPIRED`. |
| Rate limit counter | 3600s (1 hour) | Evicted silently. Next request starts a fresh counter window. |
| Lock flag | 900s (15 min) | Evicted silently. Identifier unlocked. DB has `locked_until` for audit. |
| Tenant config cache | 300s (5 min) | Evicted silently. Next request triggers DB lookup and re-caches. |

> **Critical design point:** Since Memcached has no expiry notification (unlike Redis keyspace notifications), a Spring `@Scheduled` job runs every 60 seconds to sweep the `otp_requests` table and mark any ACTIVE rows past their `expires_at` as EXPIRED, inserting a corresponding `OTP_EXPIRED` event row.

### 3.4 Postgres / AlloyDB Schema

The database contains four core tables. In production on AlloyDB, these benefit from AlloyDB's columnar engine for analytics queries. Locally, standard Postgres 16 is used with the same schema.

#### otp_requests Table

| Column | Type | Description |
|---|---|---|
| `id` | BIGSERIAL | Primary key (auto-increment) |
| `request_id` | UUID | Unique OTP lifecycle identifier (returned to client) |
| `tenant_id` | UUID | FK to `tenants.tenant_id` |
| `identifier_hash` | VARCHAR(64) | SHA-256 of phone/email (PII-free) |
| `otp_hash` | VARCHAR(64) | SHA-256 of OTP code |
| `hmac` | VARCHAR(64) | HMAC-SHA256 integrity signature |
| `status` | VARCHAR(20) | `ACTIVE`, `VERIFIED`, `EXPIRED`, `LOCKED` |
| `channel` | VARCHAR(10) | `SMS`, `EMAIL`, `VOICE` |
| `attempts_used` | INTEGER | Failed verification attempts so far |
| `resends_used` | INTEGER | Resend count so far |
| `template_id` | VARCHAR(50) | Notification template ID used |
| `created_at` | TIMESTAMP | OTP creation time |
| `expires_at` | TIMESTAMP | Expiry time (created_at + TTL) |
| `verified_at` | TIMESTAMP | Verification time (null until verified) |
| `locked_until` | TIMESTAMP | Unlock time (null unless locked) |
| `metadata` | JSONB | Pass-through metadata from client |

**Indexes:** `(tenant_id, identifier_hash, status)` for lookup; `(tenant_id, status, expires_at)` for expiry sweep; `(request_id)` unique for status queries. Partitioned by `created_at` (monthly) for query performance and retention management.

#### otp_events Table

| Column | Type | Description |
|---|---|---|
| `id` | BIGSERIAL | Primary key |
| `event_id` | UUID | Unique event identifier (idempotency key) |
| `request_id` | UUID | FK linking to `otp_requests.request_id` |
| `tenant_id` | UUID | FK to `tenants.tenant_id` |
| `event_type` | VARCHAR(20) | `OTP_SENT`, `OTP_VERIFIED`, `OTP_FAILED`, `OTP_EXPIRED`, `OTP_RESENT`, `OTP_LOCKED`, `RATE_LIMITED` |
| `channel` | VARCHAR(10) | `SMS`, `EMAIL`, `VOICE` |
| `attempt_number` | INTEGER | Which attempt this was (for verify events) |
| `failure_reason` | VARCHAR(30) | `MISMATCH`, `EXPIRED`, `LOCKED`, `RATE_LIMITED` |
| `latency_ms` | INTEGER | Time from API call to completion |
| `notification_status` | VARCHAR(20) | `SENT`, `DELIVERED`, `FAILED` (from notification service callback) |
| `client_ip_hash` | VARCHAR(64) | SHA-256 of client IP |
| `created_at` | TIMESTAMP | Event timestamp |
| `metadata` | JSONB | Pass-through metadata |

**Indexes:** `(tenant_id, created_at)` for time-range analytics; `(tenant_id, event_type, created_at)` for filtered queries. Partitioned by `created_at` (monthly). Retention: 90 days in hot storage, archived to Cloud Storage after.

### 3.5 Cache-Miss Fallback

Since Memcached is volatile (no persistence, keys evicted under memory pressure or on restart), the service includes a DB fallback path for OTP verification:

1. On `/verify`, attempt Memcached GET for `otp:{tenant_id}:{identifier}`.
2. **If cache hit:** compare hash using constant-time comparison. Fast path.
3. **If cache miss:** query Postgres for `otp_requests WHERE tenant_id = ? AND identifier_hash = ? AND status = 'ACTIVE' AND expires_at > now()`.
4. **If DB record found:** compare hash, process verification, update DB, and re-populate cache.
5. **If DB record not found:** return `410 Gone` (expired or never existed).

This ensures the service remains functional even during Memcached restarts, memory pressure evictions, or network partitions. Postgres is always the source of truth.

### 3.6 OTP Data Lifecycle Summary

| Stage | Memcached | Postgres / AlloyDB |
|---|---|---|
| **Send** | WRITE — `otp:{t}:{id}` with TTL | INSERT into `otp_requests` (ACTIVE) + INSERT `otp_events` (OTP_SENT) |
| **Verify (success)** | DELETE — key removed (single-use) | UPDATE `otp_requests` status=VERIFIED + INSERT `otp_events` (OTP_VERIFIED) |
| **Verify (fail)** | UPDATE — `attempts++` via CAS | INSERT `otp_events` (OTP_FAILED) |
| **Resend** | UPDATE — `resends++`, refresh TTL | INSERT `otp_events` (OTP_RESENT), UPDATE `expires_at` |
| **Expiry** | EVICTED — silent TTL expiry | Sweeper job: UPDATE status=EXPIRED + INSERT `otp_events` (OTP_EXPIRED) |
| **Lockout** | DELETE otp key + SET `lock:{t}:{id}` (TTL 15m) | UPDATE status=LOCKED, `locked_until` + INSERT `otp_events` (OTP_LOCKED) |
| **Cache miss** | MISS — key not found | READ fallback: query `otp_requests` where ACTIVE + not expired |

---

## 4. API Specification

All endpoints are served under `/api/v1/otp`. Every request must include an `X-API-Key` header that identifies the calling tenant. All request/response bodies use JSON. Timestamps are ISO 8601 in UTC. The `tenant_id` is derived from the API key and is never sent by the client.

### 4.1 Endpoints Overview

| Method | Endpoint | Description |
|---|---|---|
| **POST** | `/api/v1/otp/send` | Generate and send a new OTP |
| **POST** | `/api/v1/otp/verify` | Verify a submitted OTP code |
| **POST** | `/api/v1/otp/resend` | Resend the same OTP (optionally on a different channel) |
| **GET** | `/api/v1/otp/status/{requestId}` | Check OTP delivery status |
| **GET** | `/api/v1/analytics/summary` | Aggregated OTP analytics (per tenant) |
| **GET** | `/api/v1/analytics/events` | Query raw events with filters (per tenant) |
| **GET** | `/api/v1/health` | Service health check |

### 4.2 Send OTP

**Endpoint:** `POST /api/v1/otp/send`

#### Request Headers

| Header | Required | Description |
|---|---|---|
| `X-API-Key` | Yes | Tenant API key (identifies the calling application) |
| `Content-Type` | Yes | `application/json` |
| `X-Request-ID` | No | Client-provided trace ID (UUID). Auto-generated if absent. |
| `X-Idempotency-Key` | No | Prevents duplicate OTPs on network retries. |

#### Request Body

| Field | Type | Required | Description |
|---|---|---|---|
| `identifier` | String | Yes | Phone (E.164 format, e.g. `+919876543210`) or email address |
| `channel` | Enum | Yes | `SMS`, `EMAIL`, or `VOICE` |
| `otp_length` | Integer | No | 4–9 digits (default: tenant config or 6) |
| `expiry_seconds` | Integer | No | 60–600 seconds (default: tenant config or 300) |
| `template_id` | String | No | Notification template ID (default: tenant's `default_template_id`) |
| `metadata` | Object | No | Custom key-value pairs passed through to analytics |

#### Request Example

```json
{
  "identifier": "+919876543210",
  "channel": "SMS",
  "otp_length": 6,
  "template_id": "otp_login_v1",
  "metadata": {
    "purpose": "login"
  }
}
```

#### Success Response (200 OK)

```json
{
  "request_id": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "identifier": "+919876543210",
  "channel": "SMS",
  "expires_at": "2026-04-10T14:35:00Z",
  "message": "OTP sent successfully"
}
```

#### Error Responses

| Code | Error | Description |
|---|---|---|
| 400 | `INVALID_IDENTIFIER` | Phone not in E.164 format or invalid email |
| 401 | `INVALID_API_KEY` | API key not recognized or tenant is inactive |
| 409 | `OTP_ALREADY_ACTIVE` | Unexpired OTP exists for this identifier; use `/resend` |
| 429 | `RATE_LIMIT_EXCEEDED` | Too many sends for this identifier or IP; `Retry-After` header included |
| 500 | `NOTIFICATION_FAILED` | Notification service error; OTP stored and can be resent |

### 4.3 Verify OTP

**Endpoint:** `POST /api/v1/otp/verify`

Validates user-submitted OTP against stored hash. Uses constant-time comparison. On cache miss, falls back to Postgres. OTP is invalidated on success (single-use).

#### Request Body

| Field | Type | Required | Description |
|---|---|---|---|
| `identifier` | String | Yes | Same identifier used in `/send` |
| `otp` | String | Yes | OTP code entered by the user |

#### Success Response (200 OK)

```json
{
  "verified": true,
  "identifier": "+919876543210",
  "verified_at": "2026-04-10T14:32:15Z",
  "message": "OTP verified successfully"
}
```

#### Error Responses

| Code | Error | Description |
|---|---|---|
| 401 | `OTP_MISMATCH` | Wrong OTP; `remaining_attempts` included in response |
| 410 | `OTP_EXPIRED` | OTP expired or not found (cache and DB both checked) |
| 423 | `IDENTIFIER_LOCKED` | Locked after max failed attempts; `unlock_at` included |
| 429 | `RATE_LIMIT_EXCEEDED` | Too many verify attempts from this IP |

### 4.4 Resend OTP

**Endpoint:** `POST /api/v1/otp/resend`

Resends the same OTP code. Does not regenerate. Supports channel fallback (e.g., SMS → email). Enforces cooldown (30s) and max resend count. TTL is extended from resend time.

#### Request Body

| Field | Type | Required | Description |
|---|---|---|---|
| `identifier` | String | Yes | Same identifier used in `/send` |
| `channel` | Enum | No | Override channel: `SMS`, `EMAIL`, `VOICE` (defaults to original) |

#### Success Response (200 OK)

```json
{
  "request_id": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "channel": "EMAIL",
  "resends_used": 1,
  "max_resends": 3,
  "expires_at": "2026-04-10T14:40:00Z",
  "message": "OTP resent successfully"
}
```

#### Error Responses

| Code | Error | Description |
|---|---|---|
| 410 | `OTP_NOT_FOUND` | No active OTP exists; use `/send` to create a new one |
| 429 | `RESEND_LIMIT_EXCEEDED` | Maximum resend count reached |
| 429 | `COOLDOWN_ACTIVE` | Must wait before resending; `retry_after_seconds` included |

### 4.5 OTP Status

**Endpoint:** `GET /api/v1/otp/status/{requestId}`

Returns the current state of an OTP request. Does not reveal the OTP code.

#### Success Response (200 OK)

```json
{
  "request_id": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "identifier": "+91987654XXXX",
  "status": "ACTIVE",
  "channel": "SMS",
  "delivery_status": "DELIVERED",
  "attempts_used": 1,
  "max_attempts": 5,
  "resends_used": 0,
  "max_resends": 3,
  "created_at": "2026-04-10T14:30:00Z",
  "expires_at": "2026-04-10T14:35:00Z"
}
```

### 4.6 Standard Response Headers

| Header | Description |
|---|---|
| `X-Request-ID` | Echo of client-provided or auto-generated request ID |
| `X-RateLimit-Remaining` | Requests remaining in current window |
| `X-RateLimit-Reset` | Unix timestamp when rate limit window resets |
| `Retry-After` | Seconds to wait before retrying (on 429 responses) |
| `X-Tenant-ID` | Tenant UUID for the authenticated app (useful for debugging) |

### 4.7 Error Response Format

All errors follow a consistent structure:

```json
{
  "error": {
    "code": "OTP_MISMATCH",
    "message": "The submitted OTP does not match",
    "request_id": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
    "timestamp": "2026-04-10T14:32:15Z",
    "details": {
      "remaining_attempts": 3
    }
  }
}
```

---

## 5. Security Design

Security is the foundation of the OTP service. The following threat model covers attacks specific to OTP systems and the mitigations implemented.

### 5.1 Threat Model

| Threat | Mitigation | Implementation |
|---|---|---|
| Brute-force guessing | Max attempt lockout | Atomic increment in Memcached (CAS); `lock` key with 15-min TTL; DB records `locked_until` |
| Timing attack | Constant-time comparison | `MessageDigest.isEqual()` for hash comparison |
| OTP interception | Hash-only storage | SHA-256 hash in both Memcached and Postgres; plain OTP never persisted |
| Data tampering | HMAC integrity | HMAC-SHA256 over `(tenant_id + identifier + otp + timestamp)`; verified before accepting |
| Replay attack | Single-use + TTL | Cache key deleted on success; DB status set to VERIFIED; TTL enforces expiry |
| Tenant impersonation | API key per tenant | SHA-256 hashed API keys; tenant context injected server-side, never from client |
| Rate abuse | Multi-layer rate limiting | Per-tenant, per-identifier, per-IP counters in Memcached; thresholds configurable per tenant |
| Cache poisoning | CAS operations | All Memcached writes use CAS to prevent race conditions and stale overwrites |
| Network snooping | TLS everywhere | Cloud Run HTTPS; Memcached within VPC; AlloyDB with SSL; notification API mTLS |
| Enumeration attack | Uniform error timing | All error paths take the same time (sleep padding); no timing distinction between invalid identifier and wrong OTP |

### 5.2 Rate Limiting (Per Tenant)

| Limiter | Default Threshold | Window | Action on Breach |
|---|---|---|---|
| Send per identifier | 5 requests | 1 hour | 429 + `Retry-After`; configurable per tenant |
| Send per IP | 20 requests | 1 hour | 429 + `Retry-After` |
| Verify per identifier | 10 requests | 15 min | 429; lock on 5 consecutive failures |
| Resend per OTP | 3 requests | OTP lifetime | 429 with resend limit message |
| Resend cooldown | 1 request | 30 seconds | 429 with `retry_after_seconds` |

---

## 6. Analytics Design

Every OTP lifecycle event is written to the `otp_events` table in Postgres/AlloyDB in real-time. For large-scale analytics and dashboards, AlloyDB's columnar engine handles OLAP queries efficiently. Optionally, Datastream can sync to BigQuery for cross-service analytics.

### 6.1 Dashboard Metrics

| Metric | Query Pattern | Alert Threshold |
|---|---|---|
| OTP success rate (per tenant) | `VERIFIED / (VERIFIED + FAILED + EXPIRED)` per hour | Alert if < 70% over 1 hour |
| Delivery latency (p95) | Percentiles of `latency_ms` for `OTP_SENT` | Alert if p95 > 5000ms |
| Channel distribution | COUNT by channel per tenant per day | Informational |
| Failed attempt rate | `OTP_FAILED / total verifies` per hour | Alert if > 40% over 30 min |
| Lockout frequency | COUNT of `OTP_LOCKED` per tenant per day | Alert if > 100/day |
| Resend ratio | `OTP_RESENT / OTP_SENT` per day | Alert if > 60% |
| Top offending IPs | Top 10 IPs by `RATE_LIMITED + FAILED` | Review weekly |
| Tenant usage breakdown | `OTP_SENT` count per tenant per day | Billing/capacity planning |

### 6.2 Sample Analytics Queries

**Hourly success rate per tenant:**

```sql
SELECT
  t.app_name,
  date_trunc('hour', e.created_at) AS hour,
  COUNT(*) FILTER (WHERE e.event_type = 'OTP_VERIFIED') AS verified,
  COUNT(*) FILTER (WHERE e.event_type IN ('OTP_FAILED','OTP_EXPIRED')) AS failed,
  ROUND(100.0 * COUNT(*) FILTER (WHERE e.event_type = 'OTP_VERIFIED')
    / NULLIF(COUNT(*) FILTER (WHERE e.event_type IN
      ('OTP_VERIFIED','OTP_FAILED','OTP_EXPIRED')), 0), 2) AS success_pct
FROM otp_events e
JOIN tenants t ON e.tenant_id = t.tenant_id
WHERE e.created_at >= now() - interval '24 hours'
GROUP BY t.app_name, hour
ORDER BY hour DESC;
```

**Suspicious IP detection:**

```sql
SELECT
  client_ip_hash,
  tenant_id,
  COUNT(*) AS total_events,
  COUNT(*) FILTER (WHERE event_type = 'OTP_FAILED') AS failures,
  COUNT(*) FILTER (WHERE event_type = 'RATE_LIMITED') AS rate_limits
FROM otp_events
WHERE created_at >= now() - interval '1 hour'
GROUP BY client_ip_hash, tenant_id
HAVING COUNT(*) FILTER (WHERE event_type = 'OTP_FAILED') > 10
   OR COUNT(*) FILTER (WHERE event_type = 'RATE_LIMITED') > 5
ORDER BY total_events DESC
LIMIT 20;
```

**Tenant usage breakdown (last 7 days):**

```sql
SELECT
  t.app_name,
  date_trunc('day', e.created_at) AS day,
  COUNT(*) FILTER (WHERE e.event_type = 'OTP_SENT') AS sent,
  COUNT(*) FILTER (WHERE e.event_type = 'OTP_VERIFIED') AS verified,
  COUNT(*) FILTER (WHERE e.event_type = 'OTP_EXPIRED') AS expired
FROM otp_events e
JOIN tenants t ON e.tenant_id = t.tenant_id
WHERE e.created_at >= now() - interval '7 days'
GROUP BY t.app_name, day
ORDER BY day DESC, sent DESC;
```

---

## 7. Spring Boot Project Structure

### 7.1 Module Layout

```
otp-service/
├── src/main/java/com/org/otp/
│   ├── OtpServiceApplication.java
│   ├── config/
│   │   ├── MemcachedConfig.java
│   │   ├── SecurityConfig.java
│   │   ├── RateLimitConfig.java
│   │   └── DataSourceConfig.java
│   ├── controller/
│   │   ├── OtpController.java
│   │   └── AnalyticsController.java
│   ├── service/
│   │   ├── OtpService.java
│   │   ├── OtpGenerator.java
│   │   ├── HmacService.java
│   │   ├── NotificationClient.java
│   │   ├── AnalyticsService.java
│   │   ├── TenantService.java
│   │   └── ExpirySweeperService.java
│   ├── repository/
│   │   ├── OtpCacheRepository.java       (Memcached)
│   │   ├── OtpRequestRepository.java      (JPA)
│   │   ├── OtpEventRepository.java        (JPA)
│   │   └── TenantRepository.java          (JPA)
│   ├── model/
│   │   ├── dto/            (request/response DTOs)
│   │   ├── entity/         (OtpRequest, OtpEvent, Tenant)
│   │   └── enums/          (Channel, EventType, OtpStatus)
│   ├── security/
│   │   ├── ApiKeyFilter.java
│   │   ├── TenantContext.java
│   │   └── RateLimitFilter.java
│   └── exception/
│       ├── OtpException.java
│       └── GlobalExceptionHandler.java
├── src/main/resources/
│   ├── application.yml
│   ├── application-local.yml    (Postgres)
│   ├── application-gcp.yml      (AlloyDB)
│   └── db/migration/            (Flyway)
├── Dockerfile
├── cloudbuild.yaml
└── pom.xml
```

### 7.2 Key Dependencies

| Dependency | Version | Purpose |
|---|---|---|
| `spring-boot-starter-web` | 3.3.x | REST API framework |
| `spring-boot-starter-data-jpa` | 3.3.x | Postgres/AlloyDB ORM |
| `spring-boot-starter-validation` | 3.3.x | Request validation |
| `spring-boot-starter-actuator` | 3.3.x | Health checks, metrics |
| `spymemcached` or `xmemcached` | 2.x / 2.4.x | Memcached client with CAS support |
| `flyway-core` | 10.x | Database schema migrations |
| `postgresql` | 42.x | Postgres JDBC driver |
| `alloydb-jdbc-connector` | 1.x | AlloyDB IAM-based auth (GCP profile) |
| `spring-cloud-gcp-starter-secretmanager` | 5.x | Secret Manager integration |
| `micrometer-registry-prometheus` | 1.13.x | Metrics export |
| `bucket4j-core` | 8.x | In-process rate limiting fallback |
| `libphonenumber` | 8.x | Phone number validation (E.164) |

### 7.3 Configuration

**application.yml (shared):**

```yaml
otp:
  defaults:
    length: 6
    expiry-seconds: 300
    max-attempts: 5
    max-resends: 3
    resend-cooldown-seconds: 30
  expiry-sweeper:
    cron: "*/60 * * * * *"    # every 60 seconds
    batch-size: 500

memcached:
  servers: ${MEMCACHED_SERVERS:localhost:11211}
  operation-timeout-ms: 500
  max-reconnect-delay-seconds: 30

notification:
  base-url: ${NOTIFICATION_SERVICE_URL}
  timeout-ms: 5000
  retry:
    max-attempts: 3
    backoff-ms: 1000
```

**application-local.yml:**

```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/otp_service
    username: ${DB_USER:otp}
    password: ${DB_PASSWORD}
  jpa:
    hibernate.ddl-auto: validate
  flyway:
    enabled: true
```

**application-gcp.yml:**

```yaml
spring:
  datasource:
    url: jdbc:alloydb:///otp_service?cloudSqlInstance=${ALLOYDB_INSTANCE}
    username: ${DB_USER}
  cloud:
    gcp:
      alloydb:
        enable-iam-auth: true
```

---

## 8. GCP Deployment Architecture

### 8.1 Infrastructure Components

| Component | Service | Configuration |
|---|---|---|
| Compute | Cloud Run | Min 1 / Max 10 instances, 1 vCPU, 512MB RAM, concurrency 80 |
| Cache | Memcached (self-managed) | 3-node cluster on GKE, 1GB each, mcrouter for consistent hashing |
| Database | AlloyDB | Primary + read replica, 4 vCPU / 32GB, SSL, columnar engine for analytics |
| Secrets | Secret Manager | HMAC key (90-day rotation), API keys, DB credentials |
| Analytics Sync | Datastream (optional) | AlloyDB → BigQuery CDC for cross-service dashboards |
| Container Registry | Artifact Registry | Vulnerability scanning enabled |
| CI/CD | Cloud Build | Build + test + migrate + deploy on main branch push |
| Monitoring | Cloud Monitoring | Custom dashboards, uptime checks, SLO alerting |
| Networking | VPC | Cloud Run → Memcached and AlloyDB via VPC connector |

### 8.2 IAM & Service Account

The Cloud Run service runs under a dedicated service account with least-privilege permissions:

| IAM Role | Purpose |
|---|---|
| `roles/alloydb.client` | Connect to AlloyDB instances |
| `roles/secretmanager.secretAccessor` | Read secrets (HMAC keys, API credentials) |
| `roles/monitoring.metricWriter` | Export custom metrics to Cloud Monitoring |
| `roles/logging.logWriter` | Write structured logs to Cloud Logging |

### 8.3 Notification Service Integration

The OTP service calls the internal notification REST API with `template_id` and `template_variables`. The notification service handles template rendering and delivery.

**Dispatch request format:**

```json
{
  "to": "+919876543210",
  "channel": "SMS",
  "template_id": "otp_login_v1",
  "template_variables": {
    "OTP": "483921",
    "OTP_SPACED": "4 8 3 9 2 1",
    "EXPIRY_MINUTES": "5",
    "APP_NAME": "MyApp"
  },
  "priority": "HIGH",
  "metadata": {
    "source": "otp-service",
    "tenant_id": "a1b2c3d4-...",
    "request_id": "f47ac10b-..."
  }
}
```

### 8.4 SLOs & Alerting

| SLO | Target | Measurement |
|---|---|---|
| Availability | 99.9% | Non-5xx responses to `/send`, `/verify`, `/resend` over 30 days |
| Send latency (p95) | < 2 seconds | API call receipt to notification dispatch confirmation |
| Verify latency (p99) | < 200ms | API call receipt to verification response (Memcached hot path) |
| OTP delivery rate | > 95% | OTPs where notification service confirms delivery |
| Verification success rate | > 70% | OTPs eventually verified (excluding abandoned) |

| Alert | Condition | Severity | Notification |
|---|---|---|---|
| High error rate | > 5% 5xx in 5 min | Critical | PagerDuty + Slack |
| Memcached connection failure | Any connection error | Critical | PagerDuty + Slack |
| AlloyDB connection failure | Any connection error | Critical | PagerDuty + Slack |
| Send latency spike | p95 > 5s for 5 min | Warning | Slack |
| Rate limit surge | > 100 rate limits/min | Warning | Slack |
| Lockout spike | > 50 lockouts/hour | Warning | Slack + email |
| Notification failure rate | > 10% failures in 15 min | Critical | PagerDuty |

---

*End of document*
