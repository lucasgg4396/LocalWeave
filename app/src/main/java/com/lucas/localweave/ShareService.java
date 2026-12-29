package com.lucas.localweave;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import com.lucas.localweave.ftp.FtpServerManager;
import com.lucas.localweave.lan.LanDiscovery;
import com.lucas.localweave.lan.NetUtils;
import com.lucas.localweave.web.WebShareManager;

import java.util.Locale;

/** 前台服务：让共享套接字在应用切到后台后继续存活，并在通知栏显示访问地址。 */
public class ShareService extends Service {
    private static final String CHANNEL_ID = "share_server";
    private static final int NOTIFICATION_ID = 1001;
    /** 共享期间每秒确认一次局域网还在，连续 10 次都没有才停，给 WiFi 漫游留出 10 秒缓冲。 */
    private static final long LAN_CHECK_INTERVAL_MS = 1000;
    private static final int LAN_LOST_LIMIT = 10;

    /** 停止倒计时剩余秒数，0 表示没有在倒计时；首页与通知都读这个值。 */
    private static volatile int pendingStopSeconds;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int lastStartId;
    private int lostChecks;
    private int backgroundSeconds;
    private boolean destroyed;
    private WifiManager.WifiLock wifiLock;
    private PowerManager.WakeLock cpuLock;

    public static int pendingStopSeconds() {
        return pendingStopSeconds;
    }

    /**
     * 每秒自查一次局域网接口，断网后连续 10 次都没有才停自己。
     * 用轮询而不是网络回调：部分 ROM 上 onLost 不按时上报，回调时序不可预期。
     */
    private final Runnable lanWatchdog = () -> {
        if (destroyed) {
            return;
        }
        // 保活计时：界面全部退到后台后开始累加，回到前台立刻清零
        if (LocalWeaveApp.get().isInForeground()) {
            backgroundSeconds = 0;
        } else if (keepAliveExpired()) {
            stopSelf(lastStartId);
            return;
        }
        if (NetUtils.hasLanAddress()) {
            if (lostChecks > 0) {
                lostChecks = 0;
                pendingStopSeconds = 0;
                // 网络回来了：发现应答可能绑在旧接口上，重新起一遍并刷新通知里的地址
                LanDiscovery.stopResponder();
                LanDiscovery.startResponder();
                startForeground(NOTIFICATION_ID, buildNotification());
            }
            scheduleWatchdog();
            return;
        }
        lostChecks++;
        pendingStopSeconds = Math.max(0, LAN_LOST_LIMIT - lostChecks);
        if (lostChecks >= LAN_LOST_LIMIT) {
            stopSelf(lastStartId);
            return;
        }
        startForeground(NOTIFICATION_ID, buildNotification());
        scheduleWatchdog();
    };

    /** 字段初始化表达式里不能直接引用自身，把重新排期包一层方法。 */
    private void scheduleWatchdog() {
        handler.postDelayed(lanWatchdog, LAN_CHECK_INTERVAL_MS);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    getString(R.string.share_notification_channel),
                    NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId = startId;
        startForeground(NOTIFICATION_ID, buildNotification());
        // 网页服务、广播与发现应答随 FTP 一起启动；共享目录或端口变化后的重启也会走到这里
        WebShareManager.get().start();
        LanDiscovery.startResponder();
        acquireWifiLock();
        acquireCpuLock();
        startWatchdog();
        return START_NOT_STICKY;
    }

    /**
     * 息屏后 WiFi 会进入省电模式，实测电脑端访问会长时间卡住直到亮屏。
     * 共享期间持一个高性能 WifiLock，让 WiFi 保持低延迟（需 WAKE_LOCK 权限）。
     */
    private void acquireWifiLock() {
        if (wifiLock != null) {
            return;
        }
        WifiManager manager = (WifiManager) getApplicationContext()
                .getSystemService(WIFI_SERVICE);
        if (manager == null) {
            return;
        }
        WifiManager.WifiLock lock =
                manager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "localweave-share");
        lock.setReferenceCounted(false);
        try {
            lock.acquire();
        } catch (RuntimeException e) {
            // 权限或系统策略拒绝时放弃保活，不影响共享本身
            return;
        }
        wifiLock = lock;
    }

    private void releaseWifiLock() {
        if (wifiLock == null) {
            return;
        }
        try {
            wifiLock.release();
        } catch (RuntimeException ignored) {
            // 已被系统回收
        }
        wifiLock = null;
    }

    /**
     * 共享期间持一个部分唤醒锁：部分 ROM 会把没有唤醒锁的后台服务当成空闲进程冻结，
     * 冻结后套接字不再处理数据，电脑端表现为连接卡住。
     */
    private void acquireCpuLock() {
        if (cpuLock != null) {
            return;
        }
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power == null) {
            return;
        }
        PowerManager.WakeLock lock =
                power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "localweave:share");
        lock.setReferenceCounted(false);
        try {
            lock.acquire();
        } catch (RuntimeException e) {
            return;
        }
        cpuLock = lock;
    }

    private void releaseCpuLock() {
        if (cpuLock == null) {
            return;
        }
        try {
            cpuLock.release();
        } catch (RuntimeException ignored) {
            // 已被系统回收
        }
        cpuLock = null;
    }

    /** 服务起来后每秒自查一次局域网，直到服务销毁。 */
    private void startWatchdog() {
        handler.removeCallbacks(lanWatchdog);
        lostChecks = 0;
        backgroundSeconds = 0;
        pendingStopSeconds = 0;
        scheduleWatchdog();
    }

    /**
     * 退到后台满设定的保活时长就停掉共享，避免用户忘记关闭时一直持唤醒锁耗电。
     * 0 表示不限制；每次重新回到前台都会通过 watchdog 清零重新计时。
     */
    private boolean keepAliveExpired() {
        int limitMinutes = LocalWeaveApp.get().settings().getKeepAliveMinutes();
        if (limitMinutes <= 0) {
            backgroundSeconds = 0;
            return false;
        }
        backgroundSeconds++;
        return backgroundSeconds >= limitMinutes * 60;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        pendingStopSeconds = 0;
        WebShareManager.get().stop();
        LanDiscovery.stopResponder();
        releaseWifiLock();
        releaseCpuLock();
        FtpServerManager.get().stopFromService();
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        Intent intent = new Intent(this, HomeActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String address = NetUtils.primaryAddress();
        String text = getString(R.string.home_no_network);
        String detail = null;
        if (address != null) {
            text = String.format(Locale.US, "http://%s:%d", address, WebShareManager.get().port());
            detail = text + "\n" + String.format(Locale.US, "ftp://%s:%d", address,
                    FtpServerManager.get().port());
        }
        int countdown = pendingStopSeconds;
        if (countdown > 0) {
            // 倒计时期间地址已经不可用，通知栏改成剩余秒数
            text = getString(R.string.home_stop_countdown, countdown);
            detail = null;
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.mipmap.ic_launcher)
                // 标题直接放保活状态，避免折叠态被“正在共享”挤掉、后半句变成省略号
                .setContentTitle(keepAliveShortText())
                .setContentText(text)
                .setContentIntent(pending)
                .setOngoing(true);
        // 展开后第一行与折叠态标题一致，下面是访问地址和完整保活说明
        String expanded = keepAliveText() + "\n" + (detail != null ? detail : text);
        builder.setStyle(new Notification.BigTextStyle().bigText(expanded));
        return builder.build();
    }

    /** 折叠态用的短文案：空间有限，只保留“永不关闭”或“多久后停止”。 */
    private String keepAliveShortText() {
        int minutes = LocalWeaveApp.get().settings().getKeepAliveMinutes();
        if (minutes <= 0) {
            return getString(R.string.notification_keep_alive_short_unlimited);
        }
        return getString(R.string.notification_keep_alive_short_limited,
                getString(AppSettings.keepAliveLabelRes(minutes)));
    }

    /** 保活时长说明：不限制时提示永不关闭，否则说明退到后台多久后自动停止。 */
    private String keepAliveText() {
        int minutes = LocalWeaveApp.get().settings().getKeepAliveMinutes();
        if (minutes <= 0) {
            return getString(R.string.notification_keep_alive_unlimited);
        }
        return getString(R.string.notification_keep_alive_limited,
                getString(AppSettings.keepAliveLabelRes(minutes)));
    }
}
