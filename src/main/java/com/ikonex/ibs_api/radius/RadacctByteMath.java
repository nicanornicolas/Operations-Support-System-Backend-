package com.ikonex.ibs_api.radius;

/**
 * Shared 64-bit RADIUS octet math. FreeRADIUS resets Acct-Input/Output-Octets
 * to zero each time they pass 2^32-1 and rolls the session counters into
 * Acct-Input/Output-Gigawords, so a correct byte total is
 * {@code gigawords * 2^32 + octets}. Every consumer (quota enforcement,
 * accounting ingest, cockpit usage analytics) must read the SAME quantity or
 * enforcement and displayed usage disagree for heavy sessions.
 */
public final class RadacctByteMath {

    private RadacctByteMath() {
    }

    public static final long GIGAWORD_FACTOR = 4_294_967_296L; // 2^32
    private static final long MAX_UINT32 = GIGAWORD_FACTOR - 1;

    /** PostgreSQL/H2-compatible SQL for the 64-bit input (upload) byte total. */
    public static final String INPUT_TOTAL_PG =
            "(COALESCE(acctinputgigawords,0)::bigint * " + GIGAWORD_FACTOR + "::bigint + COALESCE(acctinputoctets,0)::bigint)";

    /** PostgreSQL/H2-compatible SQL for the 64-bit output (download) byte total. */
    public static final String OUTPUT_TOTAL_PG =
            "(COALESCE(acctoutputgigawords,0)::bigint * " + GIGAWORD_FACTOR + "::bigint + COALESCE(acctoutputoctets,0)::bigint)";

    /** Grand total (input + output) for quota enforcement and peak-hour cells. */
    public static final String GRAND_TOTAL_PG = INPUT_TOTAL_PG + " + " + OUTPUT_TOTAL_PG;

    /**
     * Java counterpart of the SQL totals: {@code gigawords * 2^32 + octets}.
     * Returns null when the octet counter was not reported (so "no counter" stays
     * distinct from zero traffic); a missing gigaword counter means no wrap yet.
     */
    public static Long combine(Long gigawords, Long octets) {
        if (octets == null) {
            return null;
        }
        // RADIUS octet and gigaword attributes are unsigned 32-bit. A caller passing an
        // already-combined total leaves gigawords null; it must still be non-negative.
        if (octets < 0 || (gigawords != null && (gigawords < 0 || gigawords > MAX_UINT32 || octets > MAX_UINT32))) {
            throw new com.ikonex.ibs_api.common.exception.ApiException(
                    "INVALID_ACCOUNTING_COUNTER: octets and gigawords must be unsigned 32-bit values",
                    org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        long wraps = gigawords == null ? 0L : gigawords;
        return Math.addExact(Math.multiplyExact(wraps, GIGAWORD_FACTOR), octets);
    }
}
