CREATE TABLE IF NOT EXISTS recon_run (
    run_digest            VARCHAR(64) PRIMARY KEY,
    left_digest           VARCHAR(64) NOT NULL,
    right_digest          VARCHAR(64) NOT NULL,
    policy_digest         VARCHAR(64) NOT NULL,
    status                VARCHAR(16) NOT NULL,
    matched_count         BIGINT      NOT NULL,
    break_count           BIGINT      NOT NULL,
    conservation_ok       BOOLEAN     NOT NULL,
    checkpoint_event_time TIMESTAMPTZ,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS recon_break (
    id          BIGSERIAL   PRIMARY KEY,
    run_digest  VARCHAR(64) NOT NULL REFERENCES recon_run (run_digest) ON DELETE CASCADE,
    event_index BIGINT      NOT NULL,
    event_type  VARCHAR(40) NOT NULL,
    currency    VARCHAR(3)  NOT NULL,
    delta_minor BIGINT      NOT NULL,
    entry_ids   TEXT        NOT NULL,
    payload     TEXT        NOT NULL,
    UNIQUE (run_digest, event_index)
);

CREATE INDEX IF NOT EXISTS idx_recon_break_run_type
    ON recon_break (run_digest, event_type);
