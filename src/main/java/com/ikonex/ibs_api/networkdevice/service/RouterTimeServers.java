package com.ikonex.ibs_api.networkdevice.service;

import java.util.List;

/**
 * The time servers our MikroTiks use. Given by address first: on 2026-10-23 ADRINOLD-WESTLANDS
 * restarted, its NTP server name was looked up while the line was still coming up and came back
 * as 192.168.0.1, and the router stayed 4 h 57 min slow. Session records take their times from
 * the router's clock, so its purchases showed "Paid, not connected". An address needs no lookup.
 * The KE pool name stays last, for a site where the addresses are blocked.
 */
public final class RouterTimeServers {

    /** Cloudflare's time servers (time.cloudflare.com), then the Kenyan NTP pool. */
    public static final List<String> SERVERS = List.of("162.159.200.1", "162.159.200.123", "0.ke.pool.ntp.org");

    public static final String TIME_ZONE = "Africa/Nairobi";

    /** RouterOS 7 lines that turn the NTP client on with {@link #SERVERS}; each line tolerates failure. */
    public static final String ROUTEROS_SCRIPT = buildScript();

    private RouterTimeServers() {
    }

    private static String buildScript() {
        StringBuilder script = new StringBuilder()
                .append(":do { /system ntp client set enabled=yes mode=unicast } on-error={}\n")
                .append(":do { /system ntp client servers remove [find] } on-error={}\n");
        for (String server : SERVERS) {
            script.append(":do { /system ntp client servers add address=").append(server).append(" } on-error={}\n");
        }
        return script.toString();
    }
}
