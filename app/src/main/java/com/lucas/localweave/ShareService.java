package com.lucas.localweave;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import com.lucas.localweave.ftp.FtpServerManager;
import com.lucas.localweave.lan.LanDiscovery;
import com.lucas.localweave.lan.NetUtils;
import com.lucas.localweave.web.WebShareManager;

import java.util.Locale;

/** 前台服务：让共享套接字在应用切到后台后继续存活，并在通知栏显示访问地址。 */
public class ShareService extends Service {
    private static final String CHANNEL_ID = "share_server";
    private static final int NOTIFICATION_ID = 1001;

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
        startForeground(NOTIFICATION_ID, buildNotification());
        // 网页服务、广播与发现应答随 FTP 一起启动；共享目录或端口变化后的重启也会走到这里
        WebShareManager.get().start();
        LanDiscovery.startResponder();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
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
