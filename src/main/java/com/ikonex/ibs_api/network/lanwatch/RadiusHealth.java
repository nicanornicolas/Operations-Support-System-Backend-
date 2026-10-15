package com.ikonex.ibs_api.network.lanwatch;

/**
 * Whether a router can sign customers in, judged from its own RADIUS counters.
 * <p>
 * The counters are running totals since the router started. Two readings some minutes apart
 * tell what happened in between: if requests went unanswered and not one was answered, the
 * router cannot reach the RADIUS server or holds the wrong password, and no customer can
 * sign in, whatever else looks healthy. A "reject" counts as an answer: the server spoke.
 */
public final class RadiusHealth {

    public static final String NO_RADIUS_ENTRY = "NO_RADIUS_ENTRY";

    /** Unanswered requests needed, with none answered, before the router is called failing. */
    static final int FAILING_AFTER_TIMEOUTS = 3;

    private RadiusHealth() {
    }

    public record Counters(long requests, long accepts, long rejects, long timeouts, long badReplies) {
        long answers() {
            return accepts + rejects;
        }
    }

    public enum Status {
        /** Requests were answered in the window. */
        WORKING,
        /** Requests went unanswered and none was answered. */
        NOT_WORKING,
        /** Nobody tried to sign in during the window; nothing can be said. */
        NO_ATTEMPTS,
        /** The hotspot has no RADIUS server set on the router. */
        NOT_SET_UP,
        /** The counters could not be read, or there is no earlier reading to compare with. */
        UNKNOWN
    }

    public record Verdict(Status status, long answered, long unanswered) {
    }

    /**
     * @param latest   counters at the latest check; null when they could not be read
     * @param earlier  counters at a check some minutes before; null when there is none
     * @param note     the stored note of the latest check
     */
    public static Verdict judge(Counters latest, Counters earlier, String note) {
        if (NO_RADIUS_ENTRY.equals(note)) {
            return new Verdict(Status.NOT_SET_UP, 0, 0);
        }
        if (latest == null || earlier == null) {
            return new Verdict(Status.UNKNOWN, 0, 0);
        }
        // totals that went down mean the router restarted in between: count from zero
        boolean restarted = latest.requests() < earlier.requests();
        long answered = restarted ? latest.answers() : latest.answers() - earlier.answers();
        long unanswered = restarted
                ? latest.timeouts() + latest.badReplies()
                : (latest.timeouts() - earlier.timeouts()) + (latest.badReplies() - earlier.badReplies());
        answered = Math.max(0, answered);
        unanswered = Math.max(0, unanswered);
        if (answered > 0) {
            return new Verdict(Status.WORKING, answered, unanswered);
        }
        if (unanswered >= FAILING_AFTER_TIMEOUTS) {
            return new Verdict(Status.NOT_WORKING, 0, unanswered);
        }
        return new Verdict(Status.NO_ATTEMPTS, 0, unanswered);
    }
}
