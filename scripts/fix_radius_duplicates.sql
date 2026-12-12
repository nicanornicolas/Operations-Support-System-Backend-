-- =============================================================================
-- Fix duplicate rows in radcheck and radusergroup
-- Safe to run multiple times (uses DELETE ... USING with id < b.id)
-- =============================================================================

-- Dedup radcheck: keep lowest id per (username, attribute)
DELETE FROM radcheck a USING radcheck b
WHERE a.username = b.username
  AND a.attribute = b.attribute
  AND a.id < b.id;

-- Dedup radusergroup: keep lowest id per (username, groupname, priority)
DELETE FROM radusergroup a USING radusergroup b
WHERE a.username   = b.username
  AND a.groupname  = b.groupname
  AND a.priority   = b.priority
  AND a.id < b.id;

-- Ensure unique indexes exist (idempotent, V23 may have already created them)
CREATE UNIQUE INDEX IF NOT EXISTS idx_radcheck_username_attribute
    ON radcheck (username, attribute);

CREATE UNIQUE INDEX IF NOT EXISTS idx_radusergroup_username_groupname_priority
    ON radusergroup (username, groupname, priority);
