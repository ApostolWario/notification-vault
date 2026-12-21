package com.zygisk_enc.notivault.shared;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * Classifies local and peer network addresses into LAN (RFC 1918),
 * Tailnet (Tailscale CGNAT 100.64.0.0/10 and fd7a:115c:a1e0::/48), or disallowed public IPs.
 */
public final class TailnetAddressUtil {

    private TailnetAddressUtil() {}

    public static final class LocalAddresses {
        public final List<String> lanIps;
        public final List<String> tailnetIps;

        public LocalAddresses(List<String> lanIps, List<String> tailnetIps) {
            this.lanIps = Collections.unmodifiableList(lanIps);
            this.tailnetIps = Collections.unmodifiableList(tailnetIps);
        }

        public String primaryLanIp() {
            return lanIps.isEmpty() ? "" : lanIps.get(0);
        }

        public String primaryTailnetIp() {
            return tailnetIps.isEmpty() ? "" : tailnetIps.get(0);
        }
    }

    public static LocalAddresses discoverLocalAddresses() {
        List<String> lan = new ArrayList<>();
        List<String> tailnet = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (iface == null || !iface.isUp() || iface.isLoopback()) continue;
                String name = iface.getName() != null ? iface.getName().toLowerCase(Locale.ROOT) : "";
                boolean isTunnelIface = name.startsWith("tun") || name.startsWith("tailscale") || name.startsWith("utun");

                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr == null || addr.isLoopbackAddress() || addr.isLinkLocalAddress()) continue;
                    if (!(addr instanceof Inet4Address)) continue;

                    String host = addr.getHostAddress();
                    if (host == null || host.isEmpty()) continue;

                    if (isTailnetIpv4(addr)) {
                        if (!tailnet.contains(host)) tailnet.add(host);
                    } else if (!isTunnelIface && isPrivateLanIpv4(addr)) {
                        if (!lan.contains(host)) lan.add(host);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return new LocalAddresses(lan, tailnet);
    }

    /**
     * Tailscale uses RFC 6598 CGNAT 100.64.0.0/10 (100.64.0.0 - 100.127.255.255).
     */
    public static boolean isTailnetIpv4(InetAddress addr) {
        if (!(addr instanceof Inet4Address)) return false;
        byte[] b = addr.getAddress();
        if (b == null || b.length != 4) return false;
        int first = b[0] & 0xFF;
        int second = b[1] & 0xFF;
        return first == 100 && second >= 64 && second <= 127;
    }

    /**
     * Tailscale IPv6 ULA prefix: fd7a:115c:a1e0::/48.
     */
    public static boolean isTailnetIpv6(InetAddress addr) {
        if (!(addr instanceof Inet6Address)) return false;
        byte[] b = addr.getAddress();
        if (b == null || b.length != 16) return false;
        return (b[0] & 0xFF) == 0xFD
                && (b[1] & 0xFF) == 0x7A
                && (b[2] & 0xFF) == 0x11
                && (b[3] & 0xFF) == 0x5C
                && (b[4] & 0xFF) == 0xA1
                && (b[5] & 0xFF) == 0xE0;
    }

    /**
     * RFC 1918 private LAN ranges: 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16.
     */
    public static boolean isPrivateLanIpv4(InetAddress addr) {
        if (!(addr instanceof Inet4Address)) return false;
        byte[] b = addr.getAddress();
        if (b == null || b.length != 4) return false;
        int first = b[0] & 0xFF;
        int second = b[1] & 0xFF;
        if (first == 10) return true;
        if (first == 172 && second >= 16 && second <= 31) return true;
        return first == 192 && second == 168;
    }

    /**
     * Only allows loopback, RFC 1918 private LAN, link-local, or Tailscale addresses.
     */
    public static boolean isAllowedPeerAddress(InetAddress addr) {
        if (addr == null) return false;
        if (addr.isLoopbackAddress() || addr.isLinkLocalAddress()) return true;
        return isPrivateLanIpv4(addr) || isTailnetIpv4(addr) || isTailnetIpv6(addr);
    }

    public static String classifyRoute(InetAddress addr) {
        if (addr == null) return VaultProtocol.ROUTE_OFFLINE;
        if (isTailnetIpv4(addr) || isTailnetIpv6(addr)) return VaultProtocol.ROUTE_TAILNET;
        if (isPrivateLanIpv4(addr) || addr.isLoopbackAddress() || addr.isLinkLocalAddress()) {
            return VaultProtocol.ROUTE_LAN;
        }
        return VaultProtocol.ROUTE_OFFLINE;
    }
}
