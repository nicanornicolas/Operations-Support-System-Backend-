CREATE TABLE IF NOT EXISTS _tenant_quarantine (
  id bigserial PRIMARY KEY,
  source_table text NOT NULL,
  source_pk text NOT NULL,
  reason text NOT NULL,
  legacy_company_id text,
  candidate_tenant_ids uuid[],
  detected_at timestamptz NOT NULL DEFAULT now(),
  status text NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','RESOLVED','WONT_FIX')),
  resolved_tenant_id uuid REFERENCES companies(id),
  resolved_by text,
  resolved_at timestamptz,
  note text,
  UNIQUE (source_table, source_pk)
);
