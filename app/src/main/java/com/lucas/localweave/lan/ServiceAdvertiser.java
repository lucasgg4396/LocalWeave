package com.lucas.localweave.lan;

import android.content.Context;
import android.net.wifi.WifiManager;

import com.lucas.localweave.LocalWeaveApp;
import com.lucas.localweave.web.WsdDocuments;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 让 Windows 资源管理器「网络」发现本机。
 * WS-Discovery（组播 3702）负责计算机类设备发现与元数据交换，
 * SSDP（组播 1900）提供 UPnP 入口，两者都指向网页端点，打开链接即可浏览文件。
 */
public final class ServiceAdvertiser {
    private static final String GROUP = "239.255.255.250";
    private static final int WSD_PORT = 3702;
    private static final int SSDP_PORT = 1900;
    private static final String UPNP_TYPE = "urn:schemas-upnp-org:device:Basic:1";
    private static final long REANNOUNCE_MS = 300_000L;

    private final int httpPort;
    private final String endpoint;
    private final String udn;
    private final long instanceId = System.currentTimeMillis();
    private final AtomicLong messageNumber = new AtomicLong(1);

    private MulticastSocket wsdSocket;
    private MulticastSocket ssdpSocket;
    private WifiManager.MulticastLock multicastLock;
    private volatile boolean running;

    public ServiceAdvertiser(int httpPort, String endpoint) {
        this.httpPort = httpPort;
        this.endpoint = endpoint;
        this.udn = endpoint.startsWith("urn:") ? endpoint.substring(4) : endpoint;
    }

    public void start() {
        if (running || address() == null) {
            return;
        }
        running = true;
        acquireLock();
        startThread("localweave-wsd", this::wsdLoop);
        startThread("localweave-ssdp", this::ssdpLoop);
    }

    public void stop() {
        running = false;
        MulticastSocket wsd = wsdSocket;
        MulticastSocket ssdp = ssdpSocket;
        wsdSocket = null;
        ssdpSocket = null;
        closeQuietly(wsd);
        closeQuietly(ssdp);
        releaseLock();
        announceStop();
    }

    /**
     * Bye / byebye 用一次性套接字在后台线程补发：
     * stop 会被前台服务的 onDestroy 在主线程调用，主线程做 UDP 发送会抛 NetworkOnMainThreadException。
     */
    private void announceStop() {
        final String xaddr = xaddr();
        final String location = location();
        if (xaddr == null && location == null) {
            return;
        }
        Thread thread = new Thread(() -> {
            DatagramSocket socket = null;
            try {
                InetAddress group = InetAddress.getByName(GROUP);
                socket = new DatagramSocket();
                if (xaddr != null) {
                    send(socket, WsdDocuments.bye(endpoint, xaddr, WsdDocuments.newMessageId(),
                            instanceId, messageNumber.getAndIncrement()), group, WSD_PORT);
                }
                if (location != null) {
                    String[] targets = {"upnp:rootdevice", udn, UPNP_TYPE};
                    for (String target : targets) {
                        send(socket, notifyMessage(location, target, "ssdp:byebye"), group, SSDP_PORT);
                    }
                }
            } catch (IOException ignored) {
                // 网络已断开时无需通知
            } finally {
                closeQuietly(socket);
            }
        }, "localweave-advertise-stop");
        thread.setDaemon(true);
        thread.start();
    }

    /** 接收 Probe/Resolve 并单播应答，另外定期重发 Hello 让新上线的电脑也能看到。 */
    private void wsdLoop() {
        MulticastSocket socket = null;
        try {
            InetAddress group = InetAddress.getByName(GROUP);
            socket = new MulticastSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(WSD_PORT));
            socket.joinGroup(group);
            socket.setTimeToLive(2);
            socket.setSoTimeout(1000);
            wsdSocket = socket;
            announceHello(socket, group);
            long nextAnnounce = System.currentTimeMillis() + REANNOUNCE_MS;
            while (running) {
                try {
                    DatagramPacket packet = new DatagramPacket(new byte[8192], 8192);
                    socket.receive(packet);
                    handleWsd(socket, new String(packet.getData(), 0, packet.getLength(),
                            StandardCharsets.UTF_8), packet);
                } catch (SocketTimeoutException idle) {
                    if (System.currentTimeMillis() >= nextAnnounce) {
                        announceHello(socket, group);
                        nextAnnounce = System.currentTimeMillis() + REANNOUNCE_MS;
                    }
                }
            }
        } catch (IOException ignored) {
            // 端口被占用或没有可用组播网络时只影响被发现能力
        } finally {
            closeQuietly(socket);
            wsdSocket = null;
        }
    }

    private void handleWsd(MulticastSocket socket, String message, DatagramPacket packet) {
        String action = WsdDocuments.elementValue(message, "Action>");
        if (action == null) {
            return;
        }
        String xaddr = xaddr();
        if (xaddr == null) {
            return;
        }
        String relatesTo = WsdDocuments.elementValue(message, "MessageID>");
        String reply = null;
        if (action.endsWith("/Probe")) {
            reply = WsdDocuments.probeMatches(WsdDocuments.newMessageId(), relatesTo, endpoint,
                    xaddr, instanceId, messageNumber.getAndIncrement());
        } else if (action.endsWith("/Resolve")) {
            reply = WsdDocuments.resolveMatches(WsdDocuments.newMessageId(), relatesTo, endpoint,
                    xaddr, instanceId, messageNumber.getAndIncrement());
        }
        if (reply != null) {
            send(socket, reply, packet.getAddress(), packet.getPort());
        }
    }

    private void announceHello(MulticastSocket socket, InetAddress group) {
        String xaddr = xaddr();
        if (xaddr == null) {
            return;
        }
        for (int round = 0; round < 2; round++) {
            send(socket, WsdDocuments.hello(endpoint, xaddr, WsdDocuments.newMessageId(),
                    instanceId, messageNumber.getAndIncrement()), group, WSD_PORT);
            try {
                Thread.sleep(120);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** 应答 SSDP 搜索请求，并提供启动/停止通知。 */
    private void ssdpLoop() {
        MulticastSocket socket = null;
        try {
            InetAddress group = InetAddress.getByName(GROUP);
            socket = new MulticastSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(SSDP_PORT));
            socket.joinGroup(group);
            socket.setTimeToLive(2);
            socket.setSoTimeout(1000);
            ssdpSocket = socket;
            notifyAlive(socket, group);
            while (running) {
                try {
                    DatagramPacket packet = new DatagramPacket(new byte[2048], 2048);
                    socket.receive(packet);
                    String message = new String(packet.getData(), 0, packet.getLength(),
                            StandardCharsets.ISO_8859_1);
                    if (message.startsWith("M-SEARCH")) {
                        respondSearch(socket, message, packet);
                    }
                } catch (SocketTimeoutException idle) {
                    // 继续等待搜索请求
                }
            }
        } catch (IOException ignored) {
            // 端口被占用或没有可用组播网络时只影响被发现能力
        } finally {
            closeQuietly(socket);
            ssdpSocket = null;
        }
    }

    private void respondSearch(MulticastSocket socket, String message, DatagramPacket packet) {
        String location = location();
        if (location == null) {
            return;
        }
        String searchTarget = headerValue(message, "ST");
        List<String> targets = new ArrayList<>();
        if (searchTarget == null || searchTarget.isEmpty() || "ssdp:all".equals(searchTarget)) {
            targets.add("upnp:rootdevice");
            targets.add(udn);
            targets.add(UPNP_TYPE);
        } else {
            targets.add(searchTarget);
        }
        for (String target : targets) {
            String response = "HTTP/1.1 200 OK\r\n"
                    + "CACHE-CONTROL: max-age=1800\r\n"
                    + "EXT:\r\n"
                    + "LOCATION: " + location + "\r\n"
                    + "SERVER: LocalWeave/1.0 UPnP/1.0\r\n"
                    + "ST: " + target + "\r\n"
                    + "USN: " + usn(target) + "\r\n"
                    + "Content-Length: 0\r\n\r\n";
            send(socket, response, packet.getAddress(), packet.getPort());
        }
    }

    private void notifyAlive(MulticastSocket socket, InetAddress group) {
        String location = location();
        if (location == null) {
            return;
        }
        String[] targets = {"upnp:rootdevice", udn, UPNP_TYPE};
        for (String target : targets) {
            send(socket, notifyMessage(location, target, "ssdp:alive"), group, SSDP_PORT);
        }
    }

    private String notifyMessage(String location, String target, String subtype) {
        return "NOTIFY * HTTP/1.1\r\n"
                + "HOST: " + GROUP + ":" + SSDP_PORT + "\r\n"
                + "CACHE-CONTROL: max-age=1800\r\n"
                + "LOCATION: " + location + "\r\n"
                + "NT: " + target + "\r\n"
                + "NTS: " + subtype + "\r\n"
                + "SERVER: LocalWeave/1.0 UPnP/1.0\r\n"
                + "USN: " + usn(target) + "\r\n\r\n";
    }

    private String usn(String target) {
        return "upnp:rootdevice".equals(target) || UPNP_TYPE.equals(target)
                ? udn + "::" + target : udn;
    }

    private String xaddr() {
        String address = address();
        return address == null ? null : "http://" + address + ":" + httpPort + "/wsd/device";
    }

    private String location() {
        String address = address();
        return address == null
                ? null : "http://" + address + ":" + httpPort + "/upnp/description.xml";
    }

    private static String address() {
        return NetUtils.primaryAddress();
    }

    private void acquireLock() {
        try {
            WifiManager manager = (WifiManager) LocalWeaveApp.get().getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (manager == null) {
                return;
            }
            multicastLock = manager.createMulticastLock("localweave-discovery");
            multicastLock.setReferenceCounted(false);
            multicastLock.acquire();
        } catch (RuntimeException ignored) {
            // 缺少组播权限或 Wi-Fi 不可用
            multicastLock = null;
        }
    }

    private void releaseLock() {
        if (multicastLock != null) {
            try {
                multicastLock.release();
            } catch (RuntimeException ignored) {
                // 未持有时忽略
            }
            multicastLock = null;
        }
    }

    private static void send(DatagramSocket socket, String payload, InetAddress address, int port) {
        if (socket == null || socket.isClosed()) {
            return;
        }
        try {
            byte[] data = payload.getBytes(StandardCharsets.UTF_8);
            socket.send(new DatagramPacket(data, data.length, address, port));
        } catch (IOException ignored) {
            // 发送失败只影响被发现能力
        }
    }

    private static String headerValue(String message, String name) {
        for (String line : message.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase(name)) {
                return line.substring(colon + 1).trim();
            }
        }
        return null;
    }

    private static void closeQuietly(DatagramSocket socket) {
        if (socket != null) {
            socket.close();
        }
    }

    private static void startThread(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }
}
