package com.lucas.localweave.lan;

import android.os.Build;

import com.lucas.localweave.LocalWeaveApp;
import com.lucas.localweave.ftp.FtpServerManager;

import java.io.File;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 局域网发现：
 * 1. 装了 LocalWeave 的设备在 UDP 广播应答里带上网关端口与设备名，发现快且能拿到名字；
 * 2. 再扫描本网段常见的 FTP 端口，补充其它 FTP 服务器。
 */
public final class LanDiscovery {
    private static final int DISCOVERY_PORT = 45999;
    private static final String MAGIC = "LOCALWEAVE1";
    private static final int[] FTP_PORTS = {21, 2121};
    private static final int CONNECT_TIMEOUT_MS = 300;

    public interface ScanCallback {
        void onHost(DiscoveredHost host);

        void onComplete(List<DiscoveredHost> hosts);
    }

    private static volatile boolean responderRunning;
    private static DatagramSocket responderSocket;

    private LanDiscovery() { }

    /** 应用启动时调用一次，供其它设备发现本机。 */
    public static synchronized void startResponder() {
        if (responderRunning) {
            return;
        }
        responderRunning = true;
        Thread thread = new Thread(LanDiscovery::respondLoop, "localweave-discovery");
        thread.setDaemon(true);
        thread.start();
    }

    /** 停止共享时调用：不再应答其它设备的扫描，避免空闲后台被唤醒。 */
    public static synchronized void stopResponder() {
        responderRunning = false;
        DatagramSocket socket = responderSocket;
        responderSocket = null;
        if (socket != null) {
            socket.close();
        }
    }

    private static void respondLoop() {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(DISCOVERY_PORT));
            responderSocket = socket;
            byte[] buffer = new byte[256];
            while (responderRunning) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                String request = new String(packet.getData(), 0, packet.getLength(),
                        StandardCharsets.UTF_8);
                if (!request.startsWith(MAGIC)) {
                    continue;
                }
                byte[] reply = buildReply().getBytes(StandardCharsets.UTF_8);
                socket.send(new DatagramPacket(reply, reply.length,
                        packet.getAddress(), packet.getPort()));
            }
        } catch (IOException ignored) {
            // 端口被占用或网络不可用：仅影响被发现能力
        } finally {
            if (socket != null) {
                socket.close();
            }
            synchronized (LanDiscovery.class) {
                if (responderSocket == socket) {
                    responderRunning = false;
                    responderSocket = null;
                }
            }
        }
    }

    private static String buildReply() {
        FtpServerManager manager = FtpServerManager.get();
        boolean running = manager.isRunning();
        int port = running ? manager.port() : 0;
        String name = sanitize(Build.MODEL == null ? "Android" : Build.MODEL);
        String root = "";
        try {
            File file = new File(LocalWeaveApp.get().settings().getShareRoot());
            String path = file.getName();
            root = sanitize(path == null || path.isEmpty() ? "" : path);
        } catch (RuntimeException ignored) {
            // 仅用于展示
        }
        return MAGIC + "|" + port + "|" + name + "|" + root;
    }

    private static String sanitize(String value) {
        return value.replace('|', ' ').trim();
    }

    /** 在后台线程完成广播发现与端口扫描，结果通过回调逐条返回。 */
    public static void scan(ScanCallback callback) {
        Thread thread = new Thread(() -> {
            Map<String, DiscoveredHost> found = new LinkedHashMap<>();
            scanBroadcast(found, callback);
            scanPorts(found, callback);
            callback.onComplete(new ArrayList<>(found.values()));
        }, "localweave-scan");
        thread.setDaemon(true);
        thread.start();
    }

    private static void scanBroadcast(Map<String, DiscoveredHost> found, ScanCallback callback) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(300);
            byte[] request = (MAGIC + "|discover").getBytes(StandardCharsets.UTF_8);
            InetAddress broadcast = InetAddress.getByName("255.255.255.255");
            long deadline = System.currentTimeMillis() + 2500;
            for (int round = 0; round < 3; round++) {
                socket.send(new DatagramPacket(request, request.length, broadcast, DISCOVERY_PORT));
                Thread.sleep(200);
            }
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket packet = new DatagramPacket(new byte[256], 256);
                socket.receive(packet);
                DiscoveredHost host = parseReply(
                        new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8),
                        packet.getAddress().getHostAddress());
                if (host != null && !found.containsKey(host.address)) {
                    found.put(host.address, host);
                    callback.onHost(host);
                }
            }
        } catch (SocketTimeoutException ignored) {
            // 广播应答收集结束
        } catch (IOException | InterruptedException ignored) {
            // 网络不可用时跳过广播发现
        } finally {
            if (socket != null) {
                socket.close();
            }
        }
    }

    private static DiscoveredHost parseReply(String payload, String address) {
        String[] parts = payload.split("\\|", -1);
        if (parts.length < 4 || !MAGIC.equals(parts[0])) {
            return null;
        }
        int port;
        try {
            port = Integer.parseInt(parts[1].trim());
        } catch (NumberFormatException e) {
            return null;
        }
        String name = parts[2].isEmpty() ? address : parts[2];
        return new DiscoveredHost(name, address, Math.max(0, port), true, port > 0);
    }

    private static void scanPorts(Map<String, DiscoveredHost> found, ScanCallback callback) {
        List<String> targets = NetUtils.scanTargets();
        if (targets.isEmpty()) {
            return;
        }
        ExecutorService pool = Executors.newFixedThreadPool(32);
        try {
            for (String target : targets) {
                for (int port : FTP_PORTS) {
                    pool.execute(() -> {
                        if (!isOpen(target, port)) {
                            return;
                        }
                        synchronized (found) {
                            if (found.containsKey(target)) {
                                return;
                            }
                            DiscoveredHost host = new DiscoveredHost(target, target, port, false, true);
                            found.put(target, host);
                            callback.onHost(host);
                        }
                    });
                }
            }
            pool.shutdown();
            pool.awaitTermination(20, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean isOpen(String address, int port) {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(address, port), CONNECT_TIMEOUT_MS);
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
                // 忽略
            }
        }
    }
}
