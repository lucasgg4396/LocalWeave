package com.lucas.localweave.web;

import com.lucas.localweave.AppSettings;
import com.lucas.localweave.LocalWeaveApp;
import com.lucas.localweave.lan.ServiceAdvertiser;

import java.io.File;

/**
 * 网页共享与局域网广播的统一入口。
 * 由分享服务与界面在与 FTP 相同的时机调用，共享目录或端口变化时按需重启。
 */
public final class WebShareManager {
    private static final WebShareManager INSTANCE = new WebShareManager();

    private WebServerCore core;
    private ServiceAdvertiser advertiser;
    private String currentRoot;
    private int currentPort;
    private String lastError;

    private WebShareManager() { }

    public static WebShareManager get() {
        return INSTANCE;
    }

    public synchronized boolean isRunning() {
        return core != null && core.isRunning();
    }

    /** 运行中返回实际端口，否则返回配置端口，便于界面提前展示地址。 */
    public int port() {
        WebServerCore server;
        synchronized (this) {
            server = core;
        }
        return server != null && server.isRunning()
                ? server.port() : LocalWeaveApp.get().settings().getWebPort();
    }

    public synchronized String lastError() {
        return lastError;
    }

    /** 启动或按当前设置重启；成功返回 null，失败返回可直接展示的原因。 */
    public synchronized String start() {
        AppSettings settings = LocalWeaveApp.get().settings();
        String root = settings.getShareRoot();
        int port = settings.getWebPort();
        if (isRunning() && root.equals(currentRoot) && port == currentPort) {
            return lastError;
        }
        stop();
        File folder = new File(root);
        if (!folder.isDirectory()) {
            lastError = root;
            return lastError;
        }
        WebServerCore server = new WebServerCore(port, folder, deviceName(), endpoint());
        String error = server.start();
        if (error != null) {
            lastError = error;
            return error;
        }
        core = server;
        currentRoot = root;
        currentPort = port;
        advertiser = new ServiceAdvertiser(port, endpoint());
        advertiser.start();
        lastError = null;
        return null;
    }

    public synchronized void stop() {
        if (advertiser != null) {
            advertiser.stop();
            advertiser = null;
        }
        if (core != null) {
            core.stop();
            core = null;
        }
        currentRoot = null;
        currentPort = 0;
    }

    /** 设备标识按安装稳定，重启后 Windows「网络」里仍是同一台设备。 */
    private static String endpoint() {
        return "urn:uuid:" + LocalWeaveApp.get().settings().getDeviceUuid();
    }

    private static String deviceName() {
        String model = android.os.Build.MODEL == null ? "" : android.os.Build.MODEL.trim();
        return model.isEmpty() ? "LocalWeave" : model;
    }
}
