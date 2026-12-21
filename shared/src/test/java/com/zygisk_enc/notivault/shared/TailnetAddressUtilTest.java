package com.zygisk_enc.notivault.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.net.InetAddress;
import org.junit.Test;

public class TailnetAddressUtilTest {

    @Test
    public void classifiesLanTailnetAndPublicAddresses() throws Exception {
        InetAddress lan = InetAddress.getByName("192.168.1.25");
        InetAddress lan10 = InetAddress.getByName("10.0.0.15");
        InetAddress tailnet = InetAddress.getByName("100.99.42.7");
        InetAddress publicIp = InetAddress.getByName("8.8.8.8");

        assertTrue(TailnetAddressUtil.isPrivateLanIpv4(lan));
        assertTrue(TailnetAddressUtil.isPrivateLanIpv4(lan10));
        assertFalse(TailnetAddressUtil.isTailnetIpv4(lan));

        assertTrue(TailnetAddressUtil.isTailnetIpv4(tailnet));
        assertFalse(TailnetAddressUtil.isPrivateLanIpv4(tailnet));

        assertTrue(TailnetAddressUtil.isAllowedPeerAddress(lan));
        assertTrue(TailnetAddressUtil.isAllowedPeerAddress(tailnet));
        assertFalse(TailnetAddressUtil.isAllowedPeerAddress(publicIp));

        assertEquals(VaultProtocol.ROUTE_LAN, TailnetAddressUtil.classifyRoute(lan));
        assertEquals(VaultProtocol.ROUTE_TAILNET, TailnetAddressUtil.classifyRoute(tailnet));
        assertEquals(VaultProtocol.ROUTE_OFFLINE, TailnetAddressUtil.classifyRoute(publicIp));
    }
}
