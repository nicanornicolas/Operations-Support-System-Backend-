package com.ikonex.ibs_api.networkdevice.service;

import lombok.extern.slf4j.Slf4j;
import org.snmp4j.CommunityTarget;
import org.snmp4j.PDU;
import org.snmp4j.Snmp;
import org.snmp4j.event.ResponseEvent;
import org.snmp4j.mp.SnmpConstants;
import org.snmp4j.smi.Address;
import org.snmp4j.smi.GenericAddress;
import org.snmp4j.smi.OID;
import org.snmp4j.smi.OctetString;
import org.snmp4j.smi.VariableBinding;
import org.snmp4j.transport.DefaultUdpTransportMapping;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Polls MikroTik interface throughput over SNMPv2c using IF-MIB 64-bit
 * High-Capacity counters (ifHCInOctets / ifHCOutOctets) and converts the raw
 * cumulative octet counts into real-time Mbps.
 *
 * <p>SNMP returns total bytes since boot, not speed. Speed is the delta between
 * two consecutive polls divided by the elapsed time. Per-key state (bytes +
 * timestamp) is held in a thread-safe {@link ConcurrentHashMap} so hundreds of
 * devices polled concurrently never collide. Composite key is
 * {@code deviceId:ifIndex:direction}.
 *
 * <p>64-bit counters are used because 32-bit counters (ifInOctets/ifOutOctets)
 * wrap to zero every few minutes on 1G+ links under load, producing fake
 * negative usage or multi-gigabit spikes.
 */
@Service
@Slf4j
public class SnmpTelemetryService {

    // IF-MIB High-Capacity 64-bit counter OID prefixes (ifIndex appended at call time)
    private static final String OID_IF_HC_IN_OCTETS = "1.3.6.1.2.1.31.1.1.1.6.";   // download bytes
    private static final String OID_IF_HC_OUT_OCTETS = "1.3.6.1.2.1.31.1.1.1.10.";  // upload bytes

    private static final double MEGABIT = 1_000_000.0;

    @Value("${snmp.timeout-ms:2000}")
    private int snmpTimeoutMs;

    private Snmp snmp;

    // Multi-tenant thread-safe metric cache: "deviceId:ifIndex:direction" -> last (octets, timestamp)
    private final Map<String, MetricState> metricCache = new ConcurrentHashMap<>();

    public record MetricState(long octets, long timestampMs) {}

    public record ThroughputResult(double rxMbps, double txMbps) {}

    @PostConstruct
    public void init() {
        try {
            DefaultUdpTransportMapping transport = new DefaultUdpTransportMapping();
            this.snmp = new Snmp(transport);
            this.snmp.listen();
            log.info("SNMP4J engine initialized on local UDP transport (timeout={}ms).", snmpTimeoutMs);
        } catch (IOException e) {
            log.error("Failed to initialize SNMP4J transport engine", e);
        }
    }

    @PreDestroy
    public void destroy() {
        if (snmp != null) {
            try {
                snmp.close();
                log.info("SNMP4J engine shut down cleanly.");
            } catch (IOException e) {
                log.error("Error closing SNMP engine", e);
            }
        }
    }
    /**
     * Polls the inbound and outbound 64-bit counters for one interface and
     * returns the real-time speed in Mbps for each direction. Never throws:
     * any failure (unreachable, timeout, blank community, no such OID) yields
     * {@code 0.0/0.0} so the caller's telemetry refresh is never broken.
     *
     * @param deviceId  owning device id, used to isolate cache state
     * @param ipAddress SNMP agent address (WireGuard VPN IP or LAN IP)
     * @param ifIndex   SNMP interface index to poll
     * @param community SNMPv2c read community string for this device
     */
    public ThroughputResult pollInterfaceMbps(Long deviceId, String ipAddress, int ifIndex, String community) {
        if (snmp == null) {
            log.debug("SNMP engine not initialized; skipping poll for device {}.", deviceId);
            return new ThroughputResult(0.0, 0.0);
        }
        if (community == null || community.isBlank()) {
            log.debug("No SNMP community for device {}; skipping poll.", deviceId);
            return new ThroughputResult(0.0, 0.0);
        }
        if (ipAddress == null || ipAddress.isBlank()) {
            log.debug("No SNMP address for device {}; skipping poll.", deviceId);
            return new ThroughputResult(0.0, 0.0);
        }

        try {
            long currentRxOctets = queryOidValue(ipAddress, OID_IF_HC_IN_OCTETS + ifIndex, community);
            long currentTxOctets = queryOidValue(ipAddress, OID_IF_HC_OUT_OCTETS + ifIndex, community);

            double rxMbps = updateAndCalculate(deviceId + ":" + ifIndex + ":RX", currentRxOctets);
            double txMbps = updateAndCalculate(deviceId + ":" + ifIndex + ":TX", currentTxOctets);

            return new ThroughputResult(rxMbps, txMbps);
        } catch (Exception e) {
            log.warn("SNMP poll failed for device {} ({}) ifIndex {}: {}",
                    deviceId, ipAddress, ifIndex, e.getMessage());
            return new ThroughputResult(0.0, 0.0);
        }
    }

    /**
     * Executes a single low-level SNMPv2c GET and returns the counter value.
     */
    private long queryOidValue(String ipAddress, String oidString, String community) throws IOException {
        CommunityTarget<Address> target = new CommunityTarget<>();
        target.setCommunity(new OctetString(community));
        target.setAddress(GenericAddress.parse("udp:" + ipAddress + "/161"));
        target.setRetries(1);
        target.setTimeout(snmpTimeoutMs);
        target.setVersion(SnmpConstants.version2c);

        PDU pdu = new PDU();
        pdu.add(new VariableBinding(new OID(oidString)));
        pdu.setType(PDU.GET);

        ResponseEvent<Address> response = snmp.send(pdu, target);

        if (response != null && response.getResponse() != null) {
            PDU responsePDU = response.getResponse();
            if (responsePDU.getErrorStatus() == PDU.noError && !responsePDU.getVariableBindings().isEmpty()) {
                VariableBinding vb = responsePDU.get(0);
                if (vb != null && !vb.isException()) {
                    return vb.getVariable().toLong();
                }
            }
        }
        throw new IOException("No valid SNMP response for OID: " + oidString);
    }

    /**
     * Records the current counter value against {@code cacheKey}, then returns
     * the Mbps observed since the previous reading of that key.
     */
    private double updateAndCalculate(String cacheKey, long currentOctets) {
        long now = System.currentTimeMillis();
        MetricState previous = metricCache.put(cacheKey, new MetricState(currentOctets, now));
        if (previous != null && currentOctets < previous.octets()) {
            log.info("SNMP counter rollover or reboot detected for key {}; resetting baseline.", cacheKey);
        }
        return computeMbps(previous, currentOctets, now);
    }

    /**
     * Pure throughput math. Extracted as a static function with no SNMP or clock
     * dependency so it is fully unit-testable and deterministic.
     *
     * <ul>
     *   <li>First poll (no previous state) -&gt; {@code 0.0}.</li>
     *   <li>Counter rollover / reboot (current &lt; previous) -&gt; {@code 0.0}.</li>
     *   <li>Non-positive elapsed time -&gt; {@code 0.0}.</li>
     *   <li>Otherwise {@code (deltaBytes * 8) / elapsedSeconds / 1e6}, rounded to 2dp.</li>
     * </ul>
     */
    static double computeMbps(MetricState previous, long currentOctets, long nowMs) {
        if (previous == null) {
            return 0.0; // first poll: baseline stored, speed unknown
        }
        if (currentOctets < previous.octets()) {
            return 0.0; // rollover or reboot: avoid fake spike
        }
        long octetsDelta = currentOctets - previous.octets();
        long timeDeltaMs = nowMs - previous.timestampMs();
        if (timeDeltaMs <= 0) {
            return 0.0;
        }
        double bitsPerSecond = (octetsDelta * 8.0) / (timeDeltaMs / 1000.0);
        double mbps = bitsPerSecond / MEGABIT;
        return Math.round(mbps * 100.0) / 100.0;
    }
}
