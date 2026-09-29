-- V14: Create infrastructure hierarchy tables (regions, locations, stations)
-- Ported from reference repo V7__infrastructure_hierarchy.sql

CREATE TABLE IF NOT EXISTS regions (
    idxno BIGSERIAL PRIMARY KEY,
    region_code VARCHAR(50) UNIQUE NOT NULL,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(255),
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS locations (
    idxno BIGSERIAL PRIMARY KEY,
    region_idxno BIGINT NOT NULL,
    name VARCHAR(150) NOT NULL,
    latitude NUMERIC(10, 6),
    longitude NUMERIC(10, 6),
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_location_region FOREIGN KEY (region_idxno) REFERENCES regions(idxno) ON DELETE RESTRICT
);

CREATE INDEX IF NOT EXISTS idx_location_region ON locations(region_idxno);

CREATE TABLE IF NOT EXISTS stations (
    idxno BIGSERIAL PRIMARY KEY,
    location_idxno BIGINT NOT NULL,
    name VARCHAR(150) NOT NULL,
    power_type VARCHAR(50) DEFAULT 'GRID',
    backhaul_type VARCHAR(50) DEFAULT 'FIBER',
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_station_location FOREIGN KEY (location_idxno) REFERENCES locations(idxno) ON DELETE RESTRICT
);

CREATE INDEX IF NOT EXISTS idx_station_location ON stations(location_idxno);

-- Link existing network_routers table to stations
ALTER TABLE network_routers ADD COLUMN IF NOT EXISTS station_idxno BIGINT;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'fk_router_station'
    ) THEN
        ALTER TABLE network_routers ADD CONSTRAINT fk_router_station
            FOREIGN KEY (station_idxno) REFERENCES stations(idxno) ON DELETE SET NULL;
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS idx_router_station ON network_routers(station_idxno);