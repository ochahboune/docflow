-- Docflow initial schema: works on both H2 and PostgreSQL
-- Phase 3 will add more tables via Flyway; this sets up the core ones.

CREATE TABLE IF NOT EXISTS workspace (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name        VARCHAR(255) NOT NULL,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS app_user (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username        VARCHAR(100) NOT NULL UNIQUE,
    password_hash   VARCHAR(255) NOT NULL,
    role            VARCHAR(20) NOT NULL DEFAULT 'OPERATOR',
    enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS api_key (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT NOT NULL REFERENCES app_user(id),
    key_hash    VARCHAR(255) NOT NULL UNIQUE,
    name        VARCHAR(100),
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at  TIMESTAMP
);

CREATE TABLE IF NOT EXISTS project (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id    BIGINT NOT NULL REFERENCES workspace(id),
    name            VARCHAR(255) NOT NULL,
    cloud_policy    VARCHAR(20) NOT NULL DEFAULT 'local',
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS project_member (
    project_id  BIGINT NOT NULL REFERENCES project(id),
    user_id     BIGINT NOT NULL REFERENCES app_user(id),
    role        VARCHAR(20) NOT NULL DEFAULT 'OPERATOR',
    PRIMARY KEY (project_id, user_id)
);

CREATE TABLE IF NOT EXISTS transformation (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id      BIGINT NOT NULL REFERENCES project(id),
    name            VARCHAR(255) NOT NULL,
    description     TEXT,
    definition      TEXT,           -- YAML / JSON
    review_policy   VARCHAR(20) NOT NULL DEFAULT 'review',
    version         INT NOT NULL DEFAULT 1,
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS example (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transformation_id   BIGINT NOT NULL REFERENCES transformation(id),
    document_path       VARCHAR(1000) NOT NULL,
    expected_json       TEXT NOT NULL,
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS layout (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transformation_id   BIGINT NOT NULL REFERENCES transformation(id),
    identity_key        VARCHAR(255),   -- ICE, supplier name, etc.
    state               VARCHAR(30) NOT NULL DEFAULT 'DRAFT',
    seen_count          INT NOT NULL DEFAULT 0,
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS mapping (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    layout_id       BIGINT NOT NULL REFERENCES layout(id),
    definition      TEXT NOT NULL,  -- YAML
    version         INT NOT NULL DEFAULT 1,
    state           VARCHAR(30) NOT NULL DEFAULT 'DRAFT',
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS document (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id          BIGINT NOT NULL REFERENCES project(id),
    transformation_id   BIGINT REFERENCES transformation(id),
    file_hash           VARCHAR(64) NOT NULL,
    file_name           VARCHAR(500),
    text_source         VARCHAR(20),
    page_count          INT,
    layout_id           BIGINT REFERENCES layout(id),
    status              VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS record (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    document_id     BIGINT NOT NULL REFERENCES document(id),
    status          VARCHAR(20) NOT NULL,
    data_json       TEXT,           -- extracted fields
    checks_json     TEXT,           -- check results
    path            VARCHAR(20),    -- MAPPING / MAPPING_AI / AI
    compliance_status VARCHAR(20),
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewed_at     TIMESTAMP,
    reviewed_by     BIGINT REFERENCES app_user(id)
);

CREATE TABLE IF NOT EXISTS correction (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    record_id   BIGINT NOT NULL REFERENCES record(id),
    field_name  VARCHAR(255) NOT NULL,
    old_value   TEXT,
    new_value   TEXT,
    user_id     BIGINT NOT NULL REFERENCES app_user(id),
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS job (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    type        VARCHAR(50) NOT NULL,
    state       VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    payload     TEXT,
    result      TEXT,
    error       TEXT,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at  TIMESTAMP,
    completed_at TIMESTAMP
);

CREATE TABLE IF NOT EXISTS api_call_log (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    purpose         VARCHAR(100),
    service         VARCHAR(50),    -- 'claude' | 'ollama'
    model           VARCHAR(100),
    prompt_tokens   INT,
    output_tokens   INT,
    cost_usd        DECIMAL(10,6),
    payload_json    TEXT,           -- anonymised payload
    called_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    job_id          BIGINT REFERENCES job(id)
);

CREATE TABLE IF NOT EXISTS audit_event (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT REFERENCES app_user(id),
    action      VARCHAR(100) NOT NULL,
    entity_type VARCHAR(50),
    entity_id   BIGINT,
    detail      TEXT,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS reference_table (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id  BIGINT NOT NULL REFERENCES project(id),
    name        VARCHAR(255) NOT NULL,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS reference_row (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    table_id        BIGINT NOT NULL REFERENCES reference_table(id),
    data_json       TEXT NOT NULL,
    row_index       INT NOT NULL
);

-- Default workspace and admin user are seeded by DocflowDataSeeder on first run.
