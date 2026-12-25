package com.lucas.localweave.ftp;

import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.lucas.localweave.AppSettings;
import com.lucas.localweave.LocalWeaveApp;
import com.lucas.localweave.ShareService;

import java.io.File;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** FTP 服务的进程内入口：负责启动/停止套接字与前台服务，并在状态变化时通知界面。 */
public final class FtpServerManager {
    public static final int ERROR_NONE = 0;
    public static final int ERROR_ROOT = 1;
    public static final int ERROR_PORT = 2;

    public interface Listener {
        void onServerStateChanged();
    }

    public static final class StartResult {
        public final int error;
        public final String detail;

        StartResult(int error, String detail) {
            this.error = error;
            this.detail = detail;
        }

        public boolean isSuccess() {
            return error == ERROR_NONE;
        }
    }

    private static final FtpServerManager INSTANCE = new FtpServerManager();

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private FtpServerCore core;
    private int runningPort;

    private FtpServerManager() { }

    public static FtpServerManager get() {
        return INSTANCE;
    }

    public boolean isRunning() {
        return core != null && core.isRunning();
    }

    public int port() {
        if (isRunning()) {
            return runningPort;
        }
        return LocalWeaveApp.get().settings().getFtpPort();
    }

    public synchronized StartResult start(Context context) {
        if (isRunning()) {
            return new StartResult(ERROR_NONE, null);
        }
        AppSettings settings = LocalWeaveApp.get().settings();
        File root = new File(settings.getShareRoot());
        if (!root.isDirectory() || !root.canRead() || root.listFiles() == null) {
            return new StartResult(ERROR_ROOT, settings.getShareRoot());
        }
        int port = settings.getFtpPort();
        FtpServerCore server = new FtpServerCore(port, root);
        String error = server.start();
        if (error != null) {
            return new StartResult(ERROR_PORT, error);
        }
        core = server;
        runningPort = port;
        startService(context);
        notifyListeners();
        return new StartResult(ERROR_NONE, null);
    }

    public synchronized void stop(Context context) {
        stopCore();
        if (context != null) {
            try {
                context.stopService(new Intent(context, ShareService.class));
            } catch (RuntimeException ignored) {
                // 服务未运行
            }
        }
        notifyListeners();
    }

    /** 前台服务被系统回收时同步释放端口，避免通知消失而端口仍被占用。 */
    public synchronized void stopFromService() {
        if (core != null) {
            stopCore();
            notifyListeners();
        }
    }

    /**
     * 共享目录或端口变更后重启套接字。
     * 这里只重建监听，不停止前台服务：先 stopService 再 startForegroundService 时，
     * 系统的销毁回调可能晚于新的启动请求，反而把刚建好的服务停掉。
     */
    public synchronized void restartIfRunning(Context context) {
        if (!isRunning()) {
            return;
        }
        stopCore();
        start(context);
    }

    private void stopCore() {
        if (core != null) {
            core.stop();
            core = null;
        }
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void startService(Context context) {
        Intent intent = new Intent(context, ShareService.class);
        if (Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    private void notifyListeners() {
        for (Listener listener : listeners) {
            listener.onServerStateChanged();
        }
    }
}
