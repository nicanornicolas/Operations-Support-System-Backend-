INSERT INTO flyway_schema_history (
    installed_rank, version, description, type, script, checksum,
    installed_by, installed_on, execution_time, success
)
SELECT
    23, '23', 'create radius tables', 'SQL',
    'V23__create_radius_tables.sql', NULL,
    current_user, now(), 0, true
WHERE NOT EXISTS (
    SELECT 1 FROM flyway_schema_history WHERE version = '23'
);

DELETE FROM radcheck a USING radcheck b
WHERE a.username = b.username
  AND a.attribute = b.attribute
  AND a.id < b.id;

DELETE FROM radusergroup a USING radusergroup b
WHERE a.username   = b.username
  AND a.groupname  = b.groupname
  AND a.priority   = b.priority
  AND a.id < b.id;

CREATE UNIQUE INDEX IF NOT EXISTS idx_radcheck_username_attribute
    ON radcheck (username, attribute);

CREATE UNIQUE INDEX IF NOT EXISTS idx_radusergroup_username_groupname_priority
    ON radusergroup (username, groupname, priority);
