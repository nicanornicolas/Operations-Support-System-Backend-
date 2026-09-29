-- V15: Create router_health_snapshots table for telemetry monitoring
-- Ported from reference repo V9__create_router_health_snapshots.sql

CREATE TABLE IF NOT EXISTS router_health_snapshots (
    idxno BIGSERIAL PRIMARY KEY,
    router_id BIGINT NOT NULL,
    cpu_usage INT NOT NULL,
    total_memory BIGINT NOT NULL,
    free_memory BIGINT NOT NULL,
    temperature NUMERIC(5, 2),
    active_pppoe_sessions INT DEFAULT 0,
    active_hotspot_sessions INT DEFAULT 0,
    uptime VARCHAR(50) NOT NULL,
    latency_ms INT DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_snapshot_router FOREIGN KEY (router_id) REFERENCES network_routers(idxno) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_snapshot_router_time ON router_health_snapshots(router_id, created_at DESC);