package com.vishal.harpy.shizuku;

interface IShizukuScannerService {
    /**
     * Reserved destroy method called by Shizuku when unbinding the UserService.
     */
    void destroy() = 16777114;

    /**
     * Performs a parallel ping sweep across the /24 subnet prefix (e.g. "192.168.1")
     * to populate the kernel neighbor cache, then reads ip neigh / /proc/net/arp.
     * Returns newline-separated "IP|MAC" entries.
     */
    String scanSubnet(String interfaceName, String subnetPrefix, int timeoutSeconds) = 1;

    /**
     * Reads the system ARP/neighbor table (ip neigh show with /proc/net/arp fallback).
     * Returns raw text output.
     */
    String getNeighborTable(String interfaceName) = 2;

    /**
     * Sends a single ICMP ping via system ping binary.
     */
    boolean pingHost(String ipAddress) = 3;

    /**
     * Reads the MAC address for the given network interface via sysfs or ip link.
     * Returns lowercase MAC string or empty string if unavailable.
     */
    String getInterfaceMac(String interfaceName) = 4;
}
