CREATE TABLE inference_requests (
    request_id       UUID PRIMARY KEY,
    primary_version  VARCHAR(32)  NOT NULL,
    feature_hash     CHAR(64)     NOT NULL,
    features         JSONB        NOT NULL,
    primary_output   JSONB,
    primary_label    VARCHAR(128),
    primary_score    DOUBLE PRECISION,
    primary_lat_ms   INTEGER      NOT NULL,
    cache_hit        BOOLEAN      NOT NULL DEFAULT FALSE,
    shadowed         BOOLEAN      NOT NULL DEFAULT FALSE,
    status           VARCHAR(24)  NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL
);
CREATE INDEX idx_req_created ON inference_requests (created_at DESC);

CREATE TABLE shadow_evaluations (
    id               BIGSERIAL PRIMARY KEY,
    request_id       UUID         NOT NULL,
    shadow_version   VARCHAR(32)  NOT NULL,
    primary_version  VARCHAR(32)  NOT NULL,
    status           VARCHAR(24)  NOT NULL,
    shadow_output    JSONB,
    shadow_label     VARCHAR(128),
    shadow_score     DOUBLE PRECISION,
    shadow_lat_ms    INTEGER,
    http_status      INTEGER,
    error_message    VARCHAR(512),
    is_agreed        BOOLEAN,
    score_delta      DOUBLE PRECISION,
    rel_delta        DOUBLE PRECISION,
    enqueued_at      TIMESTAMPTZ  NOT NULL,
    evaluated_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_shadow_req_ver UNIQUE (request_id, shadow_version)
);
CREATE INDEX idx_shadow_ver_time   ON shadow_evaluations (shadow_version, evaluated_at DESC);
CREATE INDEX idx_shadow_ver_status ON shadow_evaluations (shadow_version, status);

CREATE TABLE ground_truth_feedback (
    request_id       UUID PRIMARY KEY,
    actual_value     TEXT         NOT NULL,
    observed_at      TIMESTAMPTZ  NOT NULL,
    ingested_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE routing_change_log (
    id               BIGSERIAL PRIMARY KEY,
    config_version   BIGINT       NOT NULL,
    action           VARCHAR(32)  NOT NULL,
    old_config       JSONB,
    new_config       JSONB        NOT NULL,
    changed_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);
