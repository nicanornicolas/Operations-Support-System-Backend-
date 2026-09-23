# Finance Subsystem Guide

The canonical finance subsystem guide lives in the frontend repository's
FINANCE_SUBSYSTEM_GUIDE.md. It covers the canonical GAAP account code table
(legacy alias → numeric mapping), the page-by-page data-source contract for
every finance view, the reconciliation outcome legend, and the behavioral
contracts (canonicalized writes, GL-first payments ledger, idempotent
force-post with ambiguous-receipt rejection, role gating).

This file is intentionally a pointer, not a second copy, so the two
repositories cannot drift. Read the canonical copy before changing any GL
write path, reconciliation endpoint, or account code in this backend.