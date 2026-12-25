package com.lucas.localweave.ftp;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** 监听控制端口并为每个连接启动一个会话线程。 */
final class FtpServerCore {
    private final int port;
    private final File root;
    private final List<FtpSession> sessions = new ArrayList<>();

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;

    FtpServerCore(int port, File root) {
        this.port = port;
        this.root = root;
    }

    File root() {
        return root;
    }

    boolean isRunning() {
        return running;
    }

    /** 启动成功返回 null，否则返回可直接展示的错误原因。 */
    String start() {
        try {
            serverSocket = new ServerSocket();
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress(port), 32);
        } catch (IOException e) {
            closeServerSocket();
            String message = e.getMessage();
            return message == null || message.isEmpty() ? "bind failed" : message;
        }
        running = true;
        acceptThread = new Thread(this::acceptLoop, "localweave-ftp-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return null;
    }

    void stop() {
        running = false;
        closeServerSocket();
        List<FtpSession> snapshot;
        synchronized (sessions) {
            snapshot = new ArrayList<>(sessions);
            sessions.clear();
        }
        for (FtpSession session : snapshot) {
            session.close();
        }
    }

    void remove(FtpSession session) {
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
            FtpSession session = new FtpSession(this, socket);
            synchronized (sessions) {
                sessions.add(session);
            }
            Thread thread = new Thread(session, "localweave-ftp-session");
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
