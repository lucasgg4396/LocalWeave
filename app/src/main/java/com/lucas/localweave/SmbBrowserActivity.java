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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.lucas.localweave.smb.SmbConnection;
import com.lucas.localweave.smb.SmbEntry;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** 浏览电脑的 SMB 共享：先列共享名，再进目录，文件可下载到 Download/LocalWeave。 */
public class SmbBrowserActivity extends BaseActivity {
    public static final String EXTRA_NAME = "extra_name";
    public static final String EXTRA_HOST = "extra_host";
    /** 可选：直接指定共享名，跳过枚举。 */
    public static final String EXTRA_SHARE = "extra_share";

    private static final int REQUEST_WRITE = 1;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object clientLock = new Object();

    private SmbConnection connection;
    private String host;
    /** null 表示正在展示共享名列表。 */
    private String share;
    private String path = "";
    private int treeId = -1;
    private String treeShare;
    private int loadToken;

    private TextView pathView;
    private TextView statusView;
    private LinearLayout container;

    public static Intent intent(Context context, String name, String host) {
        Intent intent = new Intent(context, SmbBrowserActivity.class);
        intent.putExtra(EXTRA_NAME, name);
        intent.putExtra(EXTRA_HOST, host);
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
        String preset = getIntent().getStringExtra(EXTRA_SHARE);
        if (preset != null && !preset.isEmpty()) {
            share = preset;
        }
        requestLegacyWrite();
        load();
    }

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
        if (share != null && !path.isEmpty()) {
            load(parentOf(path));
            return;
        }
        if (share != null) {
            share = null;
            path = "";
            load();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        synchronized (clientLock) {
            if (connection != null) {
                connection.close();
                connection = null;
            }
        }
        super.onDestroy();
    }

    private String headerText() {
        String base = "smb://" + host;
        if (share == null) {
            return getString(R.string.remote_header, base + "/");
        }
        String display = path.isEmpty()
                ? base + "/" + share + "/"
                : base + "/" + share + "/" + path.replace('\\', '/') + "/";
        return getString(R.string.remote_header, display);
    }

    private void load() {
        load(share == null ? null : path);
    }

    /** target 为 null 表示刷新共享名列表，否则为共享内相对目录。 */
    private void load(final String target) {
        final int token = ++loadToken;
        final String currentShare = share;
        pathView.setText(headerText());
        statusView.setText(R.string.remote_loading);
        statusView.setVisibility(View.VISIBLE);
        container.removeAllViews();
        new Thread(() -> {
            try {
                if (currentShare == null) {
                    List<String> shares = new ArrayList<>(client().shares());
                    main.post(() -> {
                        if (token != loadToken) {
                            return;
                        }
                        renderShares(shares);
                    });
                } else {
                    int tree = treeFor(currentShare);
                    List<SmbEntry> entries = client().list(tree, target == null ? "" : target);
                    main.post(() -> {
                        if (token != loadToken) {
                            return;
                        }
                        path = target == null ? "" : target;
                        renderEntries(entries);
                    });
                }
            } catch (IOException | RuntimeException e) {
                main.post(() -> {
                    if (token == loadToken) {
                        resetClient();
                        pathView.setText(headerText());
                        statusView.setText(getString(R.string.remote_error, describe(e)));
                        statusView.setVisibility(View.VISIBLE);
                        container.removeAllViews();
                        if (currentShare == null) {
                            addRow(getString(R.string.smb_manual_share), null,
                                    this::promptShareName);
                        }
                    }
                });
            }
        }, "smb-list").start();
    }

    private int treeFor(String targetShare) throws IOException {
        synchronized (clientLock) {
            if (treeId >= 0 && targetShare.equals(treeShare)) {
                return treeId;
            }
            treeId = client().openShare(targetShare);
            treeShare = targetShare;
            return treeId;
        }
    }

    private void renderShares(List<String> shares) {
        pathView.setText(headerText());
        container.removeAllViews();
        Collections.sort(shares, String::compareToIgnoreCase);
        if (shares.isEmpty()) {
            statusView.setText(R.string.smb_no_shares);
            statusView.setVisibility(View.VISIBLE);
        } else {
            statusView.setVisibility(View.GONE);
            for (String name : shares) {
                addRow(name, null, () -> {
                    share = name;
                    path = "";
                    treeId = -1;
                    load("");
                });
            }
        }
        addRow(getString(R.string.smb_manual_share), null, this::promptShareName);
    }

    /** 枚举共享名被拒绝时（常见于只允许访客登录的 Windows），退化为手动输入。 */
    private void promptShareName() {
        final EditText input = new EditText(this);
        input.setHint(R.string.smb_manual_hint);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle(R.string.smb_manual_share)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        return;
                    }
                    share = name;
                    path = "";
                    treeId = -1;
                    load("");
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void renderEntries(List<SmbEntry> entries) {
        pathView.setText(headerText());
        container.removeAllViews();
        statusView.setVisibility(View.GONE);
        List<SmbEntry> sorted = new ArrayList<>(entries);
        Collections.sort(sorted, (left, right) -> {
            if (left.directory != right.directory) {
                return left.directory ? -1 : 1;
            }
            return left.name.compareToIgnoreCase(right.name);
        });
        if (!path.isEmpty()) {
            addRow("..", null, () -> load(parentOf(path)));
        }
        for (SmbEntry entry : sorted) {
            String summary = entry.directory ? null : formatSize(entry.size);
            addRow(entry.name, summary, () -> {
                if (entry.directory) {
                    load(childOf(path, entry.name));
                } else {
                    confirmDownload(entry.name, entry.size);
                }
            });
        }
        if (sorted.isEmpty() && path.isEmpty()) {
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
        }, "smb-download").start();
    }

    private void resetClient() {
        synchronized (clientLock) {
            if (connection != null) {
                connection.close();
                connection = null;
            }
            treeId = -1;
            treeShare = null;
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
                client().retrieve(treeFor(share), remotePath, output);
            }
            return Environment.DIRECTORY_DOWNLOADS + "/LocalWeave/" + name;
        }
        File directory = legacyDirectory();
        File target = new File(directory, name);
        try (OutputStream output = new FileOutputStream(target)) {
            client().retrieve(treeFor(share), remotePath, output);
        }
        return target.getAbsolutePath();
    }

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

    private SmbConnection client() throws IOException {
        synchronized (clientLock) {
            if (connection == null) {
                SmbConnection created = new SmbConnection(host);
                created.connect();
                connection = created;
                treeId = -1;
                treeShare = null;
            }
            return connection;
        }
    }

    private static String parentOf(String value) {
        int index = value.lastIndexOf('\\');
        return index <= 0 ? "" : value.substring(0, index);
    }

    private static String childOf(String parent, String name) {
        return parent.isEmpty() ? name : parent + "\\" + name;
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
