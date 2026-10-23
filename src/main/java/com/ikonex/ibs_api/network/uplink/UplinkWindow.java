package com.ikonex.ibs_api.network.uplink;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/** Sums a router's checks over the verdict's window: pings pooled, address changes counted. */
final class UplinkWindow {

    /** Pings per check before 23 Oct 2026, when the count was not stored. */
    static final int LEGACY_PINGS = 3;

    /**
     * One check's pings and the router's public endpoint as WireGuard saw it.
     *
     * @param sent pings sent; null for checks stored before the count was
     */
    record Sample(Instant at, Integer sent, Integer lossPct, Integer avgMs, String publicIp, Integer endpointPort) {
    }

    private UplinkWindow() {
    }

    /**
     * Loss is pooled over every ping sent, so a check of 10 counts more than one of 3. Round trips
     * are weighted by replies. A reconnect is a change of the router's public address or port
     * between consecutive checks: with a 25 s keepalive the router's NAT mapping only changes when
     * its line dropped long enough to lose it (on Starlink, also when its address is reassigned).
     */
    static UplinkVerdict.Window of(List<Sample> samples, Integer baselineMs) {
        List<Sample> ordered = samples.stream().sorted(Comparator.comparing(Sample::at)).toList();
        int checks = 0;
        long sent = 0;
        long lost = 0;
        long rttTotal = 0;
        long replies = 0;
        for (Sample s : ordered) {
            if (s.lossPct() == null) continue;
            int n = s.sent() == null || s.sent() <= 0 ? LEGACY_PINGS : s.sent();
            long l = Math.round(n * Math.min(100, Math.max(0, s.lossPct())) / 100.0);
            checks++;
            sent += n;
            lost += l;
            if (s.avgMs() != null && n - l > 0) {
                rttTotal += (long) s.avgMs() * (n - l);
                replies += n - l;
            }
        }
        Integer loss = sent == 0 ? null : (int) Math.round(lost * 100.0 / sent);
        Integer avg = replies == 0 ? null : (int) Math.round(rttTotal / (double) replies);

        int reconnects = 0;
        String previous = null;
        for (Sample s : ordered) {
            if (s.publicIp() == null || s.endpointPort() == null) continue;
            String endpoint = s.publicIp() + ":" + s.endpointPort();
            if (previous != null && !previous.equals(endpoint)) reconnects++;
            previous = endpoint;
        }
        return new UplinkVerdict.Window(checks, loss, avg, baselineMs, reconnects);
    }
}
