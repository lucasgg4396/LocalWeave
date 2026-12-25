package com.lucas.localweave.smb;

import com.lucas.localweave.lan.NetUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 扫描本网段开放的 445 端口，找出提供 SMB 共享的电脑；与 FTP 发现互不影响。 */
public final class SmbDiscovery {
    private static final int SMB_PORT = 445;
    private static final int CONNECT_TIMEOUT_MS = 400;

    public interface ScanCallback {
        void onHost(String address, String name);

        void onComplete();
    }

    private SmbDiscovery() { }

    public static void scan(ScanCallback callback) {
        Thread thread = new Thread(() -> {
            List<String> targets = NetUtils.scanTargets();
            if (targets.isEmpty()) {
                callback.onComplete();
                return;
            }
            ExecutorService pool = Executors.newFixedThreadPool(32);
            try {
                for (String target : targets) {
                    pool.execute(() -> {
                        if (isOpen(target)) {
                            callback.onHost(target, NbnsResolver.lookup(target));
                        }
                    });
                }
                pool.shutdown();
                pool.awaitTermination(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                pool.shutdownNow();
            }
            callback.onComplete();
        }, "localweave-smb-scan");
        thread.setDaemon(true);
        thread.start();
    }

    private static boolean isOpen(String address) {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(address, SMB_PORT), CONNECT_TIMEOUT_MS);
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
