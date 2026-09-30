-- V60__router_remote_access_tunnels.sql
--
-- Track 1 (Phase 1A/1B): on-demand WinBox reverse relays and WebFig browser
-- consoles over the WireGuard mesh. All tunnel lease state lives on
-- network_device (single source of truth for allocation); network_routers is
-- untouched. There is deliberately NO per-device webfig_loopback_port column:
-- the WebFig multiplexer is a single shared loopback socket (127.0.0.1:46800)
-- whose per-device gating comes from webfig_proxy_enabled + a non-expired lease.

ALTER TABLE network_device
  ADD COLUMN IF NOT EXISTS winbox_tunnel_port   INT UNIQUE,
  ADD COLUMN IF NOT EXISTS webfig_proxy_enabled BOOLEAN DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS tunnel_authorized_ip VARCHAR(45),
  ADD COLUMN IF NOT EXISTS tunnel_allocated_at  TIMESTAMP WITH TIME ZONE,
  ADD COLUMN IF NOT EXISTS tunnel_expires_at    TIMESTAMP WITH TIME ZONE;

CREATE INDEX IF NOT EXISTS idx_network_device_tunnel_port ON network_device(winbox_tunnel_port);