package com.lucas.localweave.web;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** 只读网页端点：监听端口，并为每个请求启动一个会话线程。 */
final class WebServerCore {
    private final int port;
    private final File root;
    private final String deviceName;
    private final String endpoint;
    private final List<WebSession> sessions = new ArrayList<>();

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;

    WebServerCore(int port, File root, String deviceName, String endpoint) {
        this.port = port;
        this.root = root;
        this.deviceName = deviceName;
        this.endpoint = endpoint;
    }

    int port() {
        return port;
    }

    File root() {
        return root;
    }

    String deviceName() {
        return deviceName;
    }

    String endpoint() {
        return endpoint;
    }

    /** UPnP 的 UDN 需要 uuid: 前缀，WSD 的 EndpointReference 用 urn:uuid:。 */
    String udn() {
        return endpoint.startsWith("urn:") ? endpoint.substring(4) : endpoint;
    }

    boolean isRunning() {
        return running;
    }

    /** 启动成功返回 null，否则返回可直接展示的错误原因。 */
    String start() {
        try {
            serverSocket = new ServerSocket();
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress(port), 16);
        } catch (IOException e) {
            closeServerSocket();
            String message = e.getMessage();
            return message == null || message.isEmpty() ? "bind failed" : message;
        }
        running = true;
        acceptThread = new Thread(this::acceptLoop, "localweave-web-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return null;
    }

    void stop() {
        running = false;
        closeServerSocket();
        List<WebSession> snapshot;
        synchronized (sessions) {
            snapshot = new ArrayList<>(sessions);
            sessions.clear();
        }
        for (WebSession session : snapshot) {
            session.close();
        }
    }

    void remove(WebSession session) {
        synchronized (sessions) {
            sessions.remove(session);
        }
    }

    private void acceptLoop() {
        while (running) {
            Socket socket;
            try {
                socket = serverSocket.accept();
            } catch (IOException e) {
                break;
            }
            WebSession session = new WebSession(this, socket);
            synchronized (sessions) {
                sessions.add(session);
            }
            Thread thread = new Thread(session, "localweave-web-session");
            thread.setDaemon(true);
            thread.start();
        }
    }

    private void closeServerSocket() {
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
                // 已关闭
            }
            serverSocket = null;
        }
    }
}
