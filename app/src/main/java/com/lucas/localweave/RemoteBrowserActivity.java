package com.lucas.localweave;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.method.ScrollingMovementMethod;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.lucas.localweave.lan.RemoteFtpClient;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** 浏览局域网上的其它共享目录，可进入子目录并把文件下载到本机。 */
public class RemoteBrowserActivity extends BaseActivity {
    public static final String EXTRA_NAME = "extra_name";
    public static final String EXTRA_HOST = "extra_host";
    public static final String EXTRA_PORT = "extra_port";

    private static final int REQUEST_WRITE = 1;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object clientLock = new Object();

    private RemoteFtpClient client;
    private String host;
    private int port;
    private String path = "/";
    private int loadToken;

    private TextView pathView;
    private TextView statusView;
    private LinearLayout container;

    public static Intent intent(Context context, String name, String host, int port) {
        Intent intent = new Intent(context, RemoteBrowserActivity.class);
        intent.putExtra(EXTRA_NAME, name);
        intent.putExtra(EXTRA_HOST, host);
        intent.putExtra(EXTRA_PORT, port);
        return intent;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(getIntent().getStringExtra(EXTRA_NAME));
        setContentView(R.layout.activity_remote);
        pathView = findViewById(R.id.remote_path);
        statusView = findViewById(R.id.remote_status);
        container = findViewById(R.id.remote_container);
        pathView.setMovementMethod(new ScrollingMovementMethod());
        host = getIntent().getStringExtra(EXTRA_HOST);
        port = getIntent().getIntExtra(EXTRA_PORT, 21);
        requestLegacyWrite();
        load("/");
    }

    /** Android 10 以下没有分区存储，写公共 Download 需要运行时权限。 */
    private void requestLegacyWrite() {
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQUEST_WRITE);
        }
    }

    @Override
    public void onBackPressed() {
        if (!"/".equals(path)) {
            load(parentOf(path));
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        synchronized (clientLock) {
            if (client != null) {
                client.close();
                client = null;
            }
        }
        super.onDestroy();
    }

    /** 顶部一行显示来源与当前目录，层级过深时可滚动查看。 */
    private String headerText(String target) {
        String base = "ftp://" + host + ":" + port;
        String display = "/".equals(target) ? base + "/" : base + target + "/";
        return getString(R.string.remote_header, display);
    }

    private void load(final String target) {
        final int token = ++loadToken;
        pathView.setText(headerText(target));
        statusView.setText(R.string.remote_loading);
        statusView.setVisibility(View.VISIBLE);
        container.removeAllViews();
        new Thread(() -> {
            try {
                List<RemoteFtpClient.Entry> entries = client().list(target);
                main.post(() -> {
                    if (token != loadToken) {
                        return;
                    }
                    path = target;
                    render(entries);
                });
            } catch (IOException | RuntimeException e) {
                main.post(() -> {
                    if (token == loadToken) {
                        resetClient();
                        pathView.setText(headerText(path));
                        statusView.setText(getString(R.string.remote_error, describe(e)));
                        statusView.setVisibility(View.VISIBLE);
                    }
                });
            }
        }, "remote-list").start();
    }

    private void render(List<RemoteFtpClient.Entry> entries) {
        pathView.setText(headerText(path));
        statusView.setVisibility(View.GONE);
        container.removeAllViews();
        List<RemoteFtpClient.Entry> sorted = new ArrayList<>(entries);
        Collections.sort(sorted, (left, right) -> {
            if (left.directory != right.directory) {
                return left.directory ? -1 : 1;
            }
            return left.name.compareToIgnoreCase(right.name);
        });
        if (!"/".equals(path)) {
            addRow("..", null, () -> load(parentOf(path)));
        }
        for (RemoteFtpClient.Entry entry : sorted) {
            String summary = entry.directory ? null : formatSize(entry.size);
            addRow(entry.name, summary, () -> {
                if (entry.directory) {
                    load(childOf(path, entry.name));
                } else {
                    confirmDownload(entry.name, entry.size);
                }
            });
        }
        if (sorted.isEmpty() && "/".equals(path)) {
            statusView.setText(R.string.remote_empty);
            statusView.setVisibility(View.VISIBLE);
        }
    }

    private void addRow(CharSequence title, CharSequence summary, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_setting, container, false);
        ((TextView) row.findViewById(R.id.setting_title)).setText(title);
        TextView summaryView = row.findViewById(R.id.setting_summary);
        if (summary == null) {
            summaryView.setVisibility(View.GONE);
        } else {
            summaryView.setText(summary);
        }
        row.findViewById(R.id.setting_chevron).setVisibility(View.VISIBLE);
        row.setOnClickListener(v -> action.run());
        container.addView(row);
        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        container.addView(divider, new LinearLayout.LayoutParams(-1, height));
    }

    /** 文件行点击先确认再下载，避免误触直接拉取大文件。 */
    private void confirmDownload(final String name, long size) {
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setMessage(getString(R.string.remote_download_confirm, formatSize(size)))
                .setPositiveButton(R.string.remote_download_action,
                        (dialog, which) -> download(name))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void download(final String name) {
        statusView.setText(getString(R.string.remote_downloading, name));
        statusView.setVisibility(View.VISIBLE);
        final String remote = childOf(path, name);
        new Thread(() -> {
            try {
                String saved = save(remote, name);
                main.post(() -> {
                    statusView.setVisibility(View.GONE);
                    Toast.makeText(this, getString(R.string.remote_saved, saved),
                            Toast.LENGTH_LONG).show();
                });
            } catch (IOException | RuntimeException e) {
                main.post(() -> {
                    resetClient();
                    statusView.setText(getString(R.string.remote_error, describe(e)));
                    statusView.setVisibility(View.VISIBLE);
                });
            }
        }, "remote-download").start();
    }

    /** 服务端重启或连接断开后丢弃旧连接，下一次操作重新建立。 */
    private void resetClient() {
        synchronized (clientLock) {
            if (client != null) {
                client.close();
                client = null;
            }
        }
    }

    private String save(String remotePath, String name) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, name);
            values.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
            values.put(MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/LocalWeave");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                throw new IOException("cannot create download entry");
            }
            try (OutputStream output = getContentResolver().openOutputStream(uri)) {
                if (output == null) {
                    throw new IOException("cannot open download file");
                }
                client().retrieve(remotePath, output);
            }
            return Environment.DIRECTORY_DOWNLOADS + "/LocalWeave/" + name;
        }
        File directory = legacyDirectory();
        File target = new File(directory, name);
        try (OutputStream output = new FileOutputStream(target)) {
            client().retrieve(remotePath, output);
        }
        return target.getAbsolutePath();
    }

    /** Android 10 以下同样落到公共 Download/LocalWeave；没有写权限时退回应用专属目录。 */
    private File legacyDirectory() throws IOException {
        File publicDir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "LocalWeave");
        if (publicDir.isDirectory() || publicDir.mkdirs()) {
            return publicDir;
        }
        File fallback = new File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "LocalWeave");
        if (fallback.isDirectory() || fallback.mkdirs()) {
            return fallback;
        }
        throw new IOException("cannot create directory");
    }

    private RemoteFtpClient client() throws IOException {
        synchronized (clientLock) {
            if (client == null) {
                RemoteFtpClient created = new RemoteFtpClient();
                created.connect(host, port);
                client = created;
            }
            return client;
        }
    }

    private static String parentOf(String value) {
        int index = value.lastIndexOf('/');
        return index <= 0 ? "/" : value.substring(0, index);
    }

    private static String childOf(String parent, String name) {
        return "/".equals(parent) ? "/" + name : parent + "/" + name;
    }

    private static String describe(Exception error) {
        String message = error.getMessage();
        return message == null || message.isEmpty() ? error.getClass().getSimpleName() : message;
    }

    private static String formatSize(long size) {
        if (size < 1024) {
            return size + " B";
        }
        if (size < 1024 * 1024) {
            return String.format(Locale.US, "%.1f KB", size / 1024.0);
        }
        if (size < 1024L * 1024 * 1024) {
            return String.format(Locale.US, "%.1f MB", size / (1024.0 * 1024));
        }
        return String.format(Locale.US, "%.1f GB", size / (1024.0 * 1024 * 1024));
    }
}
