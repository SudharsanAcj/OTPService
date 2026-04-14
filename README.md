# OTP Service

A production-grade, multi-tenant OTP (One-Time Password) microservice built with **Java 21**, **Spring Boot 3.x (WebFlux)**, **Memcached**, and **Postgres / AlloyDB**. Designed to run on **Google Cloud Run** with per-tenant isolation, real-time analytics, and zero PII persistence.

---

## Table of Contents

- [Overview](#overview)
- [Architecture](#architecture)
- [API Endpoints](#api-endpoints)
- [Multi-Tenancy](#multi-tenancy)
- [Prerequisites](#prerequisites)
- [Getting Started](#getting-started)
- [Configuration](#configuration)
- [Database Migrations](#database-migrations)
- [Running Tests](#running-tests)
- [Docker](#docker)
- [Deployment (GCP)](#deployment-gcp)
- [Security](#security)

---

## Overview

This service handles the full OTP lifecycle — generation, delivery, verification, resend, expiry, and analytics — for multiple internal applications from a single deployment. Each tenant (consuming app) is identified by a hashed API key and gets isolated cache keys, DB records, rate limits, and analytics.

**Key capabilities:**

| Capability | Detail |
|---|---|
| OTP generation | Cryptographically secure, configurable length (4–9 digits), HMAC-signed |
| Dual-write storage | Memcached (fast path) + Postgres/AlloyDB (source of truth) |
| Multi-channel delivery | SMS, Email, Voice — via internal Notification REST API |
| Secure verification | Constant-time hash comparison, single-use enforcement, brute-force lockout |
| Rate limiting | Per-tenant, per-identifier, per-IP with CAS-based Memcached counters |
| Audit events | Append-only `otp_events` table; every lifecycle event is persisted |
| Zero PII | Phone/email never stored — only SHA-256 hash of the identifier |

---

## Architecture

```
Client
  │  X-API-Key header
  ▼
ApiKeyFilter  ──► SHA-256(key) ──► tenants table (cached 5 min in Memcached)
  │                                  injects tenant_id into TenantContext
  ▼
RateLimitFilter  ──► per-tenant / per-identifier / per-IP counters (Memcached CAS)
  │
  ▼
OtpController
  │
  ▼
OtpService
  ├── send   ──► OtpGenerator ──► HMAC sign ──► cache (Memcached, TTL=expiry_seconds)
  │                                          ──► otp_requests + otp_events (Postgres)
  │                                          ──► NotificationClient (REST)
  │
  ├── verify ──► Memcached lookup (fast path)
  │              └── cache miss ──► DB fallback
  │              Constant-time hash compare ──► update otp_requests + otp_events
  │
  └── resend ──► reuse OTP hash ──► NotificationClient + update counters
```

### Storage model

| Store | Role |
|---|---|
| Memcached | Hot cache for OTP records, rate counters, tenant config, lockout flags |
| Postgres (local) / AlloyDB (GCP) | Durable source of truth; monthly partitioned tables |

### Memcached key patterns

| Key | Purpose |
|---|---|
| `otp:{tenant_id}:{identifier_hash}` | OTP record (JSON, TTL = expiry_seconds) |
| `rate:send:{tenant_id}:{identifier_hash}` | Send counter (TTL = 1 h) |
| `rate:send:ip:{tenant_id}:{ip}` | Per-IP send counter (TTL = 1 h) |
| `rate:verify:{tenant_id}:{identifier_hash}` | Verify attempt counter (TTL = 15 min) |
| `lock:{tenant_id}:{identifier_hash}` | Lockout flag after max failures (TTL = 15 min) |
| `tenant:config:{api_key_hash}` | Cached tenant config (TTL = 5 min) |

---

## API Endpoints

All requests require the `X-API-Key` header. The `tenant_id` is always derived server-side.

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/otp/send` | Generate and send OTP |
| `POST` | `/api/v1/otp/verify` | Verify user-submitted OTP (single-use) |
| `POST` | `/api/v1/otp/resend` | Resend same OTP, optional channel override |
| `GET` | `/api/v1/otp/status/{requestId}` | Check delivery and lifecycle status |
| `GET` | `/api/v1/analytics/summary` | Aggregated metrics per tenant |
| `GET` | `/api/v1/analytics/events` | Raw event query with filters |
| `GET` | `/api/v1/health` | Actuator health check |

### Send OTP — `POST /api/v1/otp/send`

```json
{
  "identifier": "+919876543210",
  "channel": "SMS",
  "templateId": "otp_login"
}
```

### Verify OTP — `POST /api/v1/otp/verify`

```json
{
  "identifier": "+919876543210",
  "otp": "847291",
  "requestId": "uuid"
}
```

### Resend OTP — `POST /api/v1/otp/resend`

```json
{
  "requestId": "uuid",
  "channel": "EMAIL"
}
```

---

## Multi-Tenancy

Each tenant is registered in the `tenants` table with its own:

- API key (stored as SHA-256 hash — plain key is never persisted)
- OTP length, TTL, max attempts, max resends
- Per-identifier and per-IP rate limits
- Default notification template ID

Tenant config is cached for 5 minutes in Memcached to avoid a DB hit on every request.

---

## Prerequisites

- Java 21+
- Maven 3.9+
- Docker & Docker Compose

---

## Getting Started

```bash
# 1. Start Postgres + Memcached locally
docker-compose up -d

# 2. Build
mvn clean package

# 3. Run (local profile — uses Postgres from docker-compose)
mvn spring-boot:run -Dspring-boot.run.arguments="--spring.profiles.active=local"
```

The service starts on `http://localhost:8080`.

---

## Configuration

| Profile | Database | Cache | Use |
|---|---|---|---|
| `local` | Postgres (Docker) | Memcached (Docker) | Local development |
| `gcp` | AlloyDB (IAM auth) | Memcached on GKE | Cloud Run / production |

Key properties in `application.yml`:

```yaml
app:
  otp:
    default-length: 6
    default-expiry-seconds: 300
    default-max-attempts: 5
    default-max-resends: 3
  hmac:
    secret-key: ${HMAC_SECRET_KEY}
  notification:
    base-url: ${NOTIFICATION_SERVICE_URL}
```

Secrets (`HMAC_SECRET_KEY`, DB credentials) are injected via **GCP Secret Manager** on the `gcp` profile and environment variables on `local`.

---

## Database Migrations

Flyway manages schema migrations. Migration scripts live in `src/main/resources/db/migration/`.

Flyway runs automatically on startup using a dedicated JDBC datasource (R2DBC is used at runtime; JDBC only for migrations).

```bash
# To run migrations manually
mvn flyway:migrate
```

---

## Running Tests

```bash
# All tests
mvn test

# Single class
mvn test -Dtest=OtpServiceTest

# Single method
mvn test -Dtest=OtpServiceTest#shouldVerifyOtpSuccessfully
```

Tests use Mockito and Reactor's `StepVerifier`. No Docker is required for unit tests.

---

## Docker

```bash
# Build image
mvn spring-boot:build-image

# Run with docker-compose (Postgres + Memcached + app)
docker-compose up
```

---

## Deployment (GCP)

| Component | Technology |
|---|---|
| Compute | Cloud Run (min 1, max 10 instances, concurrency 80) |
| Cache | Self-managed Memcached on GKE (3 nodes, mcrouter) |
| Database | AlloyDB primary + read replica |
| CI/CD | Cloud Build — build → test → Flyway migrate → deploy on `main` push |
| Secrets | Secret Manager (HMAC key rotated every 90 days) |
| Networking | VPC connector (Cloud Run ↔ Memcached / AlloyDB) |

---

## Security

- **API key hashing** — SHA-256; plain key never stored or logged.
- **Identifier hashing** — Phone/email SHA-256 hashed before storage; PII never persisted.
- **OTP hashing** — Only SHA-256 of the OTP is stored; plain OTP is never written anywhere.
- **Constant-time comparison** — `MessageDigest.isEqual()` used for all hash comparisons to prevent timing attacks.
- **CAS writes** — All Memcached counters use Check-And-Set to prevent race conditions.
- **Brute-force protection** — Lockout after configurable max failed attempts (default 5); lockout TTL 15 min.
- **Rate limiting** — Per-tenant, per-identifier, and per-IP send/verify limits enforced at the filter layer.
