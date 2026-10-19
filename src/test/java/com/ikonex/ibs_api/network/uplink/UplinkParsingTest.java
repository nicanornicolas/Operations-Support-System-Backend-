package com.ikonex.ibs_api.network.uplink;

import com.ikonex.ibs_api.networkdevice.util.WireGuardInterface;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Parsing of RouterOS replies, `wg show dump` and ipinfo.io answers. */
class UplinkParsingTest {

    @Test
    void pingTotalsComeFromTheLastReply() {
        var replies = List.of(
                Map.of("seq", "0", "host", "1.1.1.1", "time", "48ms", "sent", "1", "received", "1", "packet-loss", "0"),
                Map.of("seq", "1", "host", "1.1.1.1", "status", "timeout", "sent", "2", "received", "1", "packet-loss", "50"),
                Map.of("seq", "2", "host", "1.1.1.1", "time", "52ms", "sent", "3", "received", "2", "packet-loss", "33",
                        "avg-rtt", "50ms123us"));
        var ping = RouterUplinkProbe.parsePing(replies);
        assertThat(ping.lossPct()).isEqualTo(33);
        assertThat(ping.avgMs()).isEqualTo(50);
    }

    @Test
    void pingWithoutPacketLossFieldUsesSentAndReceived() {
        var ping = RouterUplinkProbe.parsePing(List.of(Map.of("sent", "3", "received", "0")));
        assertThat(ping.lossPct()).isEqualTo(100);
        assertThat(ping.avgMs()).isNull();
    }

    @Test
    void routerOsDurations() {
        assertThat(RouterUplinkProbe.durationMillis("23ms")).isEqualTo(23);
        assertThat(RouterUplinkProbe.durationMillis("1s200ms")).isEqualTo(1200);
        assertThat(RouterUplinkProbe.durationMillis("800us")).isZero();
        assertThat(RouterUplinkProbe.durationMillis("")).isNull();
    }

    @Test
    void defaultRouteMustBeActiveAndEnabled() {
        assertThat(RouterUplinkProbe.hasActiveDefaultRoute(List.of(
                Map.of("dst-address", "0.0.0.0/0", "active", "true", "gateway", "192.168.1.1")))).isTrue();
        assertThat(RouterUplinkProbe.hasActiveDefaultRoute(List.of(
                Map.of("dst-address", "0.0.0.0/0", "active", "false")))).isFalse();
        assertThat(RouterUplinkProbe.hasActiveDefaultRoute(List.of())).isFalse();
    }

    @Test
    void wanRunningWhenAnyWanInterfaceRuns() {
        var ifaces = List.of(Map.of("name", "ether1", "running", "false"), Map.of("name", "lte1", "running", "true"),
                Map.of("name", "bridge", "running", "true"));
        assertThat(RouterUplinkProbe.anyRunning(ifaces, List.of("ether1", "lte1"))).isTrue();
        assertThat(RouterUplinkProbe.anyRunning(ifaces, List.of("ether1"))).isFalse();
    }

    @Test
    void wireGuardDumpByTunnelAddress() throws Exception {
        String dump = String.join("\n",
                "SERVERPRIVATEKEYxxxxxxxxxxxxxxxxxxxxxxxxxxx=\tSERVERPUBLICKEYxxxxxxxxxxxxxxxxxxxxxxxxxxxx=\t51820\toff",
                "uEyzb3X1IlI8btvGhysB1KsQc9FbIgeUtd0oR2i1Q1k=\t(none)\t102.204.179.18:38631\t10.8.16.7/32\t1760724000\t1024\t2048\t25",
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa=\t(none)\t(none)\t10.8.16.2/32\t0\t0\t0\toff");
        Method parse = WireGuardInterface.class.getDeclaredMethod("parseDump", String.class);
        parse.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, WireGuardInterface.PeerStatus> peers = (Map<String, WireGuardInterface.PeerStatus>) parse.invoke(null, dump);

        assertThat(peers).containsOnlyKeys("10.8.16.7", "10.8.16.2");
        var k = peers.get("10.8.16.7");
        assertThat(k.endpointIp()).isEqualTo("102.204.179.18");
        assertThat(k.endpointPort()).isEqualTo(38631);
        assertThat(k.latestHandshake()).isEqualTo(Instant.ofEpochSecond(1760724000));
        var never = peers.get("10.8.16.2");
        assertThat(never.endpointIp()).isNull();
        assertThat(never.latestHandshake()).isNull();
    }

    @Test
    void providerNames() {
        assertThat(IspLookup.shortName("AS14593 Space Exploration Technologies Corporation")).isEqualTo("Starlink");
        assertThat(IspLookup.shortName("AS33771 Safaricom Limited\n")).isEqualTo("Safaricom");
        assertThat(IspLookup.shortName("AS64500 Some Other ISP")).isEqualTo("Some Other ISP");
        assertThat(IspLookup.shortName("")).isNull();
    }

    @Test
    void onlyPublicAddressesAreLookedUp() {
        assertThat(IspLookup.isPublicIpv4("129.222.147.170")).isTrue();
        assertThat(IspLookup.isPublicIpv4("10.8.16.7")).isFalse();
        assertThat(IspLookup.isPublicIpv4("100.72.1.9")).isFalse();
        assertThat(IspLookup.isPublicIpv4("192.168.88.1")).isFalse();
        assertThat(IspLookup.isPublicIpv4("not-an-ip")).isFalse();
    }
}
