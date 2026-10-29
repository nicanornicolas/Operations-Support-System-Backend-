package com.ikonex.ibs_api.network.uplink;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * When the system last heard from one router, by each channel, and what to do about a silence
 * (the router page's contact panel; the field guide's Card F, "router lost contact").
 * <p>
 * Built from the uplink checks of the last 14 days, the server's WireGuard peers read now, the
 * router's device record and its latest setup command. Added after the Tukutane incident of
 * 16-20 Oct: the routers page said "offline" and nothing more, so nobody could tell a site with
 * no power from a router that had been changed on site, or from a record that had lost its key.
 * </p>
 *
 * @param latest              the latest uplink check; null when the router has never been checked
 * @param historyFrom         the oldest stored check: "since" times cannot reach further back
 * @param lastTunnelAt        the last WireGuard handshake
 * @param lastSignInReportAt  the last RADIUS accounting from the router (customers signing in or online)
 * @param lastLoginAt         the last time the system logged in to the router's API
 * @param contactLostAt       the first check after the last good one, while the router is out of contact;
 *                            null when in contact, or when no good check is stored (lost before historyFrom)
 * @param serverHasTunnel     the server holds a peer for the router's tunnel address; null when unreadable
 * @param serverKeyMatches    that peer's key is the one in the router's record; null when either is missing
 * @param linkedByZtp         the router has at least one zero-touch setup command
 * @param recordHasKey        the router's device record holds its tunnel key; null without a device record
 * @param completedCommands   setup commands that ran to the end
 */
public record RouterContact(long routerId, String routerName, String tunnelIp, UplinkStore.Check latest,
                            Instant historyFrom, Instant lastTunnelAt, Instant lastSignInReportAt,
                            Instant lastLoginAt, Instant contactLostAt,
                            String publicIp, String provider, Instant publicIpSince,
                            String previousPublicIp, String previousProvider, Instant previousPublicIpUntil,
                            Boolean serverHasTunnel, Boolean serverKeyMatches,
                            boolean linkedByZtp, Boolean recordHasKey, int completedCommands,
                            SetupCommand lastCommand, List<Finding> findings) {

    public enum Level { RED, AMBER, INFO }

    /** One plain-language finding with what to do; RED first. */
    public record Finding(Level level, String text) {
    }

    /** The router's latest zero-touch setup command. */
    public record SetupCommand(String status, Instant issuedAt, Instant fetchedAt, Instant updatedAt,
                               Instant expiresAt) {
    }

    static final ZoneId EAT = ZoneId.of("Africa/Nairobi");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH).withZone(EAT);
    /** A public address that changed within this long ago is worth pointing out. */
    static final Duration RECENT_ADDRESS_CHANGE = Duration.ofDays(7);
    /** A fetched script that has not reported back after this long did not finish. */
    static final Duration SCRIPT_UNFINISHED_AFTER = Duration.ofHours(1);

    /** The same contact with its findings worked out. */
    RouterContact withFindings(Instant now) {
        return new RouterContact(routerId, routerName, tunnelIp, latest, historyFrom, lastTunnelAt, lastSignInReportAt,
                lastLoginAt, contactLostAt, publicIp, provider, publicIpSince, previousPublicIp, previousProvider,
                previousPublicIpUntil, serverHasTunnel, serverKeyMatches, linkedByZtp, recordHasKey,
                completedCommands, lastCommand, findings(now));
    }

    List<Finding> findings(Instant now) {
        List<Finding> out = new ArrayList<>();
        if (linkedByZtp && Boolean.FALSE.equals(recordHasKey)) {
            out.add(new Finding(Level.RED, "This router's record has lost its tunnel key. After a server restart its "
                    + "tunnel will not come back. Platform admin: repair the record before anything else "
                    + "(router onboarding runbook)."));
        } else if (linkedByZtp && Boolean.FALSE.equals(serverHasTunnel)) {
            out.add(new Finding(Level.RED, "The server does not hold this router's tunnel. "
                    + "Platform admin: restart ibs-api; it puts the tunnels back."));
        }
        if (Boolean.FALSE.equals(serverKeyMatches)) {
            out.add(new Finding(Level.AMBER, "The tunnel on the server uses a different key from the router's record. "
                    + "Platform admin: check the server's tunnel list before the router is linked again."));
        }

        String status = latest == null ? null : latest.status();
        if ("DOWN".equals(status)) {
            out.add(new Finding(Level.RED, "No contact " + since(contactLostAt) + ": neither the management tunnel nor "
                    + "customer sign-ins. Call the site: is the router powered, and does the site's own internet work? "
                    + "If both do and it is still silent after 15 minutes, call the platform admin. "
                    + "Do not reset or reconfigure the router."));
        } else if ("TUNNEL_FAULT".equals(status)) {
            out.add(new Finding(Level.AMBER, "Customers are signing in, but the management tunnel has been silent "
                    + since(lastTunnelAt) + ". Disconnects, speed changes and remote management do not reach the router. "
                    + "The technician checks the router's WireGuard settings with the office on the phone; "
                    + "do not reset the router."));
        } else if ("UNKNOWN".equals(status)) {
            out.add(new Finding(Level.INFO, "Not on the management tunnel and no recent customer sign-ins: "
                    + "this router cannot be checked."));
        }
        if (loginFailing()) {
            out.add(new Finding(Level.AMBER, "The tunnel is up, but the system cannot log in to the router"
                    + (lastLoginAt == null ? "" : " (last worked " + at(lastLoginAt) + ")")
                    + ". Its API account or service settings were changed on the router. "
                    + "Find out who changed it and why; do not reset the router."));
        }
        if (latest != null && latest.wanListMissesUplink()) {
            out.add(new Finding(Level.AMBER, latest.drift() + ". Until then the router's internet port is not "
                    + "protected by the system's firewall. Do not run the setup command again to fix it: on a "
                    + "router whose internet is on an SFP port or a VLAN it turns that port into a customer port."));
        }

        if (previousPublicIp != null && publicIpSince != null
                && publicIpSince.isAfter(now.minus(RECENT_ADDRESS_CHANGE))) {
            out.add(new Finding(Level.INFO, "The router's public address changed on " + at(publicIpSince) + ": was "
                    + previousPublicIp + named(previousProvider) + ", now " + publicIp + named(provider)
                    + ". The site's internet now comes from another source or provider."));
        }

        if (lastCommand != null) {
            boolean expired = "EXPIRED".equals(lastCommand.status())
                    || ("PENDING".equals(lastCommand.status()) && lastCommand.expiresAt() != null
                    && lastCommand.expiresAt().isBefore(now));
            if ("PENDING".equals(lastCommand.status()) && !expired) {
                out.add(new Finding(Level.INFO, "A setup command issued " + at(lastCommand.issuedAt())
                        + " is waiting to be run on the router (valid until " + at(lastCommand.expiresAt()) + ")."));
            } else if (expired && lastCommand.fetchedAt() == null && completedCommands == 0) {
                out.add(new Finding(Level.AMBER, "The setup command issued " + at(lastCommand.issuedAt())
                        + " expired without the router fetching it: this router was never linked. "
                        + "Issue a new command at the next site visit."));
            } else if ("DELIVERED".equals(lastCommand.status()) && lastCommand.fetchedAt() != null
                    && lastCommand.fetchedAt().isBefore(now.minus(SCRIPT_UNFINISHED_AFTER))) {
                out.add(new Finding(Level.AMBER, "The router fetched its setup script on " + at(lastCommand.fetchedAt())
                        + " but never reported that it finished. Technician: run "
                        + "/log print where message~\"IBS ZTP\" and send the output to the office."));
            }
        }
        out.sort((a, b) -> a.level().compareTo(b.level()));
        return List.copyOf(out);
    }

    /** The latest check reached the router over a live tunnel but could not log in. */
    private boolean loginFailing() {
        return latest != null
                && inContact(latest.status())
                && latest.handshakeAgeS() != null
                && RouterUplinkCollector.LOGIN_FAILED.equals(latest.probeError());
    }

    /** A status of a check that reached the router over its tunnel: its internet may be slow or poor, but it answers. */
    static boolean inContact(String status) {
        return "UP".equals(status) || "SLOW".equals(status) || "DEGRADED".equals(status);
    }

    private String since(Instant when) {
        if (when != null) return "since " + at(when);
        return historyFrom == null ? "for some time" : "since before " + at(historyFrom);
    }

    static String at(Instant when) {
        return when == null ? "an unknown time" : WHEN.format(when);
    }

    private static String named(String provider) {
        return provider == null || provider.isBlank() ? "" : " (" + provider + ")";
    }
}
