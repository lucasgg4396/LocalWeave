package com.lucas.localweave.lan;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 读取本机局域网 IPv4 地址，并推导出需要扫描的同网段地址。 */
public final class NetUtils {
    private static final int MAX_SCAN_HOSTS = 512;

    private NetUtils() { }

    public static List<String> ipv4Addresses() {
        List<String> result = new ArrayList<>();
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback()) {
                    continue;
                }
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (!(address instanceof Inet4Address)
                            || address.isLoopbackAddress() || address.isLinkLocalAddress()) {
                        continue;
                    }
                    String host = address.getHostAddress();
                    if (host != null && !result.contains(host)) {
                        result.add(host);
                    }
                }
            }
        } catch (SocketException ignored) {
            // 无网络时返回空列表
        }
        return result;
    }

    public static String primaryAddress() {
        List<String> addresses = ipv4Addresses();
        return addresses.isEmpty() ? null : addresses.get(0);
    }

    /**
     * 是否还有能承载局域网共享的接口（WiFi、热点、有线）。
     * 只看接口类型不看地址数量：切到蜂窝后仍有 IPv4，但此时共享对同网段设备已经无意义。
     */
    public static boolean hasLanAddress() {
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback()) {
                    continue;
                }
                String name = network.getName();
                if (name == null || !isLanInterface(name)) {
                    continue;
                }
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (address instanceof Inet4Address
                            && !address.isLoopbackAddress() && !address.isLinkLocalAddress()) {
                        return true;
                    }
                }
            }
        } catch (SocketException ignored) {
            // 读取接口失败时按没有局域网处理
        }
        return false;
    }

    private static boolean isLanInterface(String name) {
        return name.startsWith("wlan") || name.startsWith("ap")
                || name.startsWith("softap") || name.startsWith("eth");
    }

    /** 以本机地址的 /24 为范围生成扫描目标，跳过自身地址。 */
    public static List<String> scanTargets() {
        List<String> targets = new ArrayList<>();
        for (String address : ipv4Addresses()) {
            int lastDot = address.lastIndexOf('.');
            if (lastDot <= 0) {
                continue;
            }
            String prefix = address.substring(0, lastDot + 1);
            for (int i = 1; i <= 254; i++) {
                String candidate = prefix + i;
                if (candidate.equals(address) || targets.contains(candidate)) {
                    continue;
                }
                targets.add(candidate);
                if (targets.size() >= MAX_SCAN_HOSTS) {
                    return targets;
                }
            }
        }
        return targets;
    }
}
