-- ============================================================================
-- Widen mpesa_reconciliation_entry.outcome to include AUTO_HEALED.
--
-- DarajaReconciliationService.reconcileWindow writes outcome = 'AUTO_HEALED' on a
-- successful auto-heal (DarajaReconciliationService.java:232), but the baseline
-- constraint permits only {MATCHED, UNMATCHED_IN_IBS, UNMATCHED_IN_DARAJA, AMBIGUOUS}.
-- Every successful auto-heal therefore raised DataIntegrityViolationException and
-- rolled back the ENTIRE reconcileWindow transaction -- so one orphan PaymentIntent
-- discarded the whole day's sweep, including the rows that had matched cleanly.
--
-- Audit before applying: SELECT outcome, count(*) FROM mpesa_reconciliation_entry
-- GROUP BY outcome; -- nothing outside the four original values can exist, because the
-- old constraint forbade it.
--
-- Rollback: re-adding the four-value check is only safe while no AUTO_HEALED row
-- exists. Once one is written, keep this widened constraint and accept it.
-- ============================================================================

ALTER TABLE mpesa_reconciliation_entry
  DROP CONSTRAINT IF EXISTS mpesa_reconciliation_entry_outcome_check;

ALTER TABLE mpesa_reconciliation_entry
  ADD CONSTRAINT mpesa_reconciliation_entry_outcome_check
  CHECK (outcome IN ('MATCHED', 'UNMATCHED_IN_IBS', 'UNMATCHED_IN_DARAJA', 'AMBIGUOUS', 'AUTO_HEALED'));
