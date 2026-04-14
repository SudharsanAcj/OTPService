-- ============================================================
-- OTP Service Schema — V1
-- Partitioned tables for otp_requests and otp_events
-- ============================================================

-- ===== TENANTS =====
CREATE TABLE IF NOT EXISTS tenants (
    tenant_id           UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    app_name            VARCHAR(100) NOT NULL UNIQUE,
    api_key_hash        VARCHAR(64)  NOT NULL UNIQUE,
    otp_length          INTEGER      NOT NULL DEFAULT 6  CHECK (otp_length BETWEEN 4 AND 9),
    expiry_seconds      INTEGER      NOT NULL DEFAULT 300 CHECK (expiry_seconds BETWEEN 60 AND 600),
    max_attempts        INTEGER      NOT NULL DEFAULT 5,
    max_resends         INTEGER      NOT NULL DEFAULT 3,
    rate_limit_send     INTEGER      NOT NULL DEFAULT 5,
    rate_limit_send_ip  INTEGER      NOT NULL DEFAULT 20,
    default_template_id VARCHAR(50),
    is_active           BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE OR REPLACE FUNCTION update_updated_at_column()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = now();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_tenants_updated_at
    BEFORE UPDATE ON tenants
    FOR EACH ROW EXECUTE FUNCTION update_updated_at_column();

-- ===== OTP REQUESTS (partitioned by created_at monthly) =====
CREATE TABLE IF NOT EXISTS otp_requests (
    id              BIGSERIAL,
    request_id      UUID         NOT NULL DEFAULT gen_random_uuid(),
    tenant_id       UUID         NOT NULL,  -- FK enforced at application layer (partitioned table constraint)
    identifier_hash VARCHAR(64)  NOT NULL,
    otp_hash        VARCHAR(64)  NOT NULL,
    hmac            VARCHAR(64)  NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    channel         VARCHAR(10)  NOT NULL,
    attempts_used   INTEGER      NOT NULL DEFAULT 0,
    resends_used    INTEGER      NOT NULL DEFAULT 0,
    template_id     VARCHAR(50),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ  NOT NULL,
    verified_at     TIMESTAMPTZ,
    locked_until    TIMESTAMPTZ,
    metadata        JSONB,
    PRIMARY KEY (id, created_at)
) PARTITION BY RANGE (created_at);

-- request_id must include created_at (partition key) for uniqueness on partitioned tables
CREATE UNIQUE INDEX otp_requests_request_id_idx   ON otp_requests (request_id, created_at);
CREATE INDEX otp_requests_lookup_idx              ON otp_requests (tenant_id, identifier_hash, status);
CREATE INDEX otp_requests_expiry_sweep_idx        ON otp_requests (status, expires_at) WHERE status = 'ACTIVE';

-- Partitions for 2026
CREATE TABLE otp_requests_2026_04 PARTITION OF otp_requests FOR VALUES FROM ('2026-04-01') TO ('2026-05-01');
CREATE TABLE otp_requests_2026_05 PARTITION OF otp_requests FOR VALUES FROM ('2026-05-01') TO ('2026-06-01');
CREATE TABLE otp_requests_2026_06 PARTITION OF otp_requests FOR VALUES FROM ('2026-06-01') TO ('2026-07-01');
CREATE TABLE otp_requests_2026_07 PARTITION OF otp_requests FOR VALUES FROM ('2026-07-01') TO ('2026-08-01');
CREATE TABLE otp_requests_2026_08 PARTITION OF otp_requests FOR VALUES FROM ('2026-08-01') TO ('2026-09-01');
CREATE TABLE otp_requests_2026_09 PARTITION OF otp_requests FOR VALUES FROM ('2026-09-01') TO ('2026-10-01');
CREATE TABLE otp_requests_2026_10 PARTITION OF otp_requests FOR VALUES FROM ('2026-10-01') TO ('2026-11-01');
CREATE TABLE otp_requests_2026_11 PARTITION OF otp_requests FOR VALUES FROM ('2026-11-01') TO ('2026-12-01');
CREATE TABLE otp_requests_2026_12 PARTITION OF otp_requests FOR VALUES FROM ('2026-12-01') TO ('2027-01-01');
CREATE TABLE otp_requests_2027_01 PARTITION OF otp_requests FOR VALUES FROM ('2027-01-01') TO ('2027-02-01');
CREATE TABLE otp_requests_2027_02 PARTITION OF otp_requests FOR VALUES FROM ('2027-02-01') TO ('2027-03-01');
CREATE TABLE otp_requests_2027_03 PARTITION OF otp_requests FOR VALUES FROM ('2027-03-01') TO ('2027-04-01');

-- ===== OTP EVENTS (partitioned by created_at monthly) =====
CREATE TABLE IF NOT EXISTS otp_events (
    id                   BIGSERIAL,
    event_id             UUID         NOT NULL DEFAULT gen_random_uuid(),
    request_id           UUID         NOT NULL,
    tenant_id            UUID         NOT NULL,  -- FK enforced at application layer
    event_type           VARCHAR(20)  NOT NULL,
    channel              VARCHAR(10),
    attempt_number       INTEGER,
    failure_reason       VARCHAR(30),
    latency_ms           INTEGER,
    notification_status  VARCHAR(20),
    client_ip_hash       VARCHAR(64),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    metadata             JSONB,
    PRIMARY KEY (id, created_at)
) PARTITION BY RANGE (created_at);

CREATE INDEX otp_events_tenant_time_idx  ON otp_events (tenant_id, created_at DESC);
CREATE INDEX otp_events_type_time_idx    ON otp_events (tenant_id, event_type, created_at DESC);
CREATE INDEX otp_events_request_idx      ON otp_events (request_id);

-- Partitions for 2026
CREATE TABLE otp_events_2026_04 PARTITION OF otp_events FOR VALUES FROM ('2026-04-01') TO ('2026-05-01');
CREATE TABLE otp_events_2026_05 PARTITION OF otp_events FOR VALUES FROM ('2026-05-01') TO ('2026-06-01');
CREATE TABLE otp_events_2026_06 PARTITION OF otp_events FOR VALUES FROM ('2026-06-01') TO ('2026-07-01');
CREATE TABLE otp_events_2026_07 PARTITION OF otp_events FOR VALUES FROM ('2026-07-01') TO ('2026-08-01');
CREATE TABLE otp_events_2026_08 PARTITION OF otp_events FOR VALUES FROM ('2026-08-01') TO ('2026-09-01');
CREATE TABLE otp_events_2026_09 PARTITION OF otp_events FOR VALUES FROM ('2026-09-01') TO ('2026-10-01');
CREATE TABLE otp_events_2026_10 PARTITION OF otp_events FOR VALUES FROM ('2026-10-01') TO ('2026-11-01');
CREATE TABLE otp_events_2026_11 PARTITION OF otp_events FOR VALUES FROM ('2026-11-01') TO ('2026-12-01');
CREATE TABLE otp_events_2026_12 PARTITION OF otp_events FOR VALUES FROM ('2026-12-01') TO ('2027-01-01');
CREATE TABLE otp_events_2027_01 PARTITION OF otp_events FOR VALUES FROM ('2027-01-01') TO ('2027-02-01');
CREATE TABLE otp_events_2027_02 PARTITION OF otp_events FOR VALUES FROM ('2027-02-01') TO ('2027-03-01');
CREATE TABLE otp_events_2027_03 PARTITION OF otp_events FOR VALUES FROM ('2027-03-01') TO ('2027-04-01');
