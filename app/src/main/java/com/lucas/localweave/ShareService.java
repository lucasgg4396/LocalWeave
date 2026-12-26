package com.lucas.localweave;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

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
    private boolean destroyed;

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
        startWatchdog();
        return START_NOT_STICKY;
    }

    /** 服务起来后每秒自查一次局域网，直到服务销毁。 */
    private void startWatchdog() {
        handler.removeCallbacks(lanWatchdog);
        lostChecks = 0;
        pendingStopSeconds = 0;
        scheduleWatchdog();
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        pendingStopSeconds = 0;
        WebShareManager.get().stop();
        LanDiscovery.stopResponder();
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
                .setContentTitle(getString(R.string.share_notification_title))
                .setContentText(text)
                .setContentIntent(pending)
                .setOngoing(true);
        if (detail != null) {
            builder.setStyle(new Notification.BigTextStyle().bigText(detail));
        }
        return builder.build();
    }
}
