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
import android.text.Editable;
import android.text.TextWatcher;
import android.text.method.ScrollingMovementMethod;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 浏览电脑的 SMB 共享：先列共享名，再进目录，文件可下载到 Download/LocalWeave。 */
public class SmbBrowserActivity extends BaseActivity {
    public static final String EXTRA_NAME = "extra_name";
    public static final String EXTRA_HOST = "extra_host";
    /** 可选：直接指定共享名，跳过枚举。 */
    public static final String EXTRA_SHARE = "extra_share";

    private static final int REQUEST_WRITE = 1;
    /** 记住每台电脑用过的共享名，枚举被拒时可直接点进去，不必每次手输。 */
    private static final String PREFS_SHARES = "smb_share_memory";
    private static final int REMEMBER_LIMIT = 3;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object clientLock = new Object();
    /** 所有网络请求串行执行：同一个 SMB 连接不能并发收发，否则响应会互相串台。 */
    private final ExecutorService loader = Executors.newSingleThreadExecutor();

    private SmbConnection connection;
    private String host;
    /** null 表示正在展示共享名列表。 */
    private String share;
    /** 最近一次枚举到的共享名，手动添加时用来判断是否重复。 */
    private final List<String> shareList = new ArrayList<>();
    private String path = "";
    private int treeId = -1;
    private String treeShare;
    private int loadToken;

    private TextView pathView;
    private TextView statusView;
    private LinearLayout container;
    private View shareBar;
    private EditText shareName;
    private Button shareConfirm;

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
        bindShareInput();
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
        loader.shutdownNow();
        // 关闭连接放到后台：主线程等它结束会超过输入事件的 5 秒阈值，被判为无响应。
        closeInBackground(takeConnection());
        super.onDestroy();
    }

    /** 取出当前连接并清空字段，不停留任何锁，供主线程安全调用。 */
    private SmbConnection takeConnection() {
        synchronized (clientLock) {
            SmbConnection current = connection;
            connection = null;
            return current;
        }
    }

    private void closeInBackground(final SmbConnection stale) {
        if (stale == null) {
            return;
        }
        new Thread(stale::close, "smb-close").start();
    }

    private String headerText() {
        String base = "smb://" + host;
        if (share == null) {
            return getString(R.string.remote_header_browse, base + "/");
        }
        String display = path.isEmpty()
                ? base + "/" + share + "/"
                : base + "/" + share + "/" + path.replace('\\', '/') + "/";
        return getString(R.string.remote_header_browse, display);
    }

    private void load() {
        load(share == null ? null : path);
    }

    /** target 为 null 表示刷新共享名列表，否则为共享内相对目录。 */
    private void load(final String target) {
        if (loader.isShutdown()) {
            return;
        }
        final int token = ++loadToken;
        final String currentShare = share;
        // 先更新导航状态：加载期间连续按返回时，层级判断仍然是对的
        path = target == null ? "" : target;
        showShareInput(currentShare == null);
        pathView.setText(headerText());
        statusView.setText(R.string.remote_loading);
        statusView.setVisibility(View.VISIBLE);
        container.removeAllViews();
        loader.execute(() -> {
            // 排队期间已经有更新的请求，这条直接作废，避免白等一次慢请求
            if (token != loadToken) {
                return;
            }
            List<String> shareNames = null;
            List<SmbEntry> entries = null;
            try {
                if (currentShare == null) {
                    shareNames = new ArrayList<>(client().shares());
                } else {
                    int tree = treeFor(currentShare);
                    entries = client().list(tree, target == null ? "" : target);
                }
            } catch (IOException | RuntimeException e) {
                // 连接可能已经错位，先丢掉再提示，否则下次请求会继续用坏连接
                resetClient();
                final String detail = describe(e);
                main.post(() -> {
                    if (token != loadToken) {
                        return;
                    }
                    pathView.setText(headerText());
                    String message = getString(R.string.remote_error, detail);
                    if (currentShare == null) {
                        message = looksLikeEnumDenied(detail)
                                ? getString(R.string.smb_enum_denied)
                                : message + "\n" + getString(R.string.smb_enum_denied);
                    }
                    statusView.setText(message);
                    statusView.setVisibility(View.VISIBLE);
                    container.removeAllViews();
                    if (currentShare == null) {
                        shareList.clear();
                        addManualShares();
                    }
                });
                return;
            }
            final List<String> names = shareNames;
            final List<SmbEntry> listing = entries;
            main.post(() -> {
                if (token != loadToken) {
                    return;
                }
                if (currentShare == null) {
                    renderShares(names);
                } else {
                    renderEntries(listing);
                }
            });
        });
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
        shareList.clear();
        shareList.addAll(shares);
        pathView.setText(headerText());
        container.removeAllViews();
        Collections.sort(shares, String::compareToIgnoreCase);
        if (shares.isEmpty()) {
            statusView.setText(R.string.smb_no_shares);
            statusView.setVisibility(View.VISIBLE);
        } else {
            statusView.setVisibility(View.GONE);
            for (String name : shares) {
                addRow(name, null, true, () -> enter(name));
            }
        }
        addManualShares();
    }

    /** 手动添加过的共享名（枚举不到或当时被拒的），带「手动添加」标记和删除按钮。 */
    private void addManualShares() {
        for (String name : rememberedShares()) {
            if (!containsShare(shareList, name)) {
                addManualRow(name);
            }
        }
    }

    private void addManualRow(String name) {
        View row = getLayoutInflater().inflate(R.layout.item_browser, container, false);
        ((TextView) row.findViewById(R.id.setting_title)).setText(name);
        ((TextView) row.findViewById(R.id.setting_summary))
                .setText(R.string.smb_manual_added);
        View forget = row.findViewById(R.id.setting_action);
        forget.setVisibility(View.VISIBLE);
        forget.setOnClickListener(v -> {
            removeRemembered(name);
            renderShares(new ArrayList<>(shareList));
        });
        row.setOnClickListener(v -> enter(name));
        container.addView(row);
        addDivider();
    }

    private static boolean containsShare(List<String> shares, String name) {
        for (String item : shares) {
            if (item.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    private void enter(String name) {
        share = name;
        path = "";
        treeId = -1;
        load("");
    }

    private List<String> rememberedShares() {
        String raw = getSharedPreferences(PREFS_SHARES, MODE_PRIVATE).getString(memoryKey(), "");
        List<String> names = new ArrayList<>();
        if (raw != null) {
            for (String part : raw.split("\n")) {
                String name = part.trim();
                if (!name.isEmpty()) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private void remember(String name) {
        List<String> names = rememberedShares();
        names.remove(name);
        names.add(0, name);
        while (names.size() > REMEMBER_LIMIT) {
            names.remove(names.size() - 1);
        }
        saveRemembered(names);
    }

    private void removeRemembered(String name) {
        List<String> names = rememberedShares();
        names.remove(name);
        saveRemembered(names);
    }

    private void saveRemembered(List<String> names) {
        StringBuilder raw = new StringBuilder();
        for (String item : names) {
            if (raw.length() > 0) {
                raw.append('\n');
            }
            raw.append(item);
        }
        getSharedPreferences(PREFS_SHARES, MODE_PRIVATE).edit()
                .putString(memoryKey(), raw.toString()).apply();
    }

    private String memoryKey() {
        return "host_" + host;
    }

    /** 共享名列表页底部常驻输入条：用于打开枚举不到的隐藏共享（如 C$）。 */
    private void bindShareInput() {
        shareBar = findViewById(R.id.remote_share_bar);
        shareName = findViewById(R.id.remote_share_name);
        shareConfirm = findViewById(R.id.remote_share_confirm);
        shareName.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                shareConfirm.setVisibility(text.toString().trim().isEmpty()
                        ? View.GONE : View.VISIBLE);
            }
        });
        shareConfirm.setOnClickListener(v -> verifyShareName());
        shareName.setOnEditorActionListener((v, actionId, event) -> {
            verifyShareName();
            return true;
        });
    }

    private void showShareInput(boolean visible) {
        int visibility = visible ? View.VISIBLE : View.GONE;
        shareBar.setVisibility(visibility);
        findViewById(R.id.remote_share_divider).setVisibility(visibility);
        if (!visible) {
            shareName.setText("");
            hideKeyboard();
        }
    }

    private void hideKeyboard() {
        InputMethodManager manager =
                (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(shareName.getWindowToken(), 0);
        }
        shareName.clearFocus();
    }

    /**
     * 校验输入的共享名：已在列表里就提示；能连上就作为「手动添加」加入列表（不直接进入）；
     * 连不上就提示，页面保持不动。
     */
    private void verifyShareName() {
        final String name = shareName.getText().toString().trim();
        if (name.isEmpty() || !shareConfirm.isEnabled()) {
            return;
        }
        if (containsShare(shareList, name)) {
            toast(getString(R.string.smb_share_listed));
            return;
        }
        shareConfirm.setEnabled(false);
        if (loader.isShutdown()) {
            return;
        }
        loader.execute(() -> {
            // 0 表示可用；否则记录要提示的文案（连不上 / 连上但不能列目录，如 IPC$ 管道共享）
            int outcome = R.string.smb_share_missing;
            try {
                int tree = client().openShare(name);
                try {
                    client().list(tree, "");
                    outcome = 0;
                } catch (IOException | RuntimeException e) {
                    outcome = R.string.smb_share_not_browsable;
                }
            } catch (IOException | RuntimeException ignored) {
                outcome = R.string.smb_share_missing;
            }
            final int result = outcome;
            main.post(() -> {
                shareConfirm.setEnabled(true);
                if (result != 0) {
                    toast(getString(result));
                    return;
                }
                remember(name);
                shareName.setText("");
                shareConfirm.setVisibility(View.GONE);
                hideKeyboard();
                renderShares(new ArrayList<>(shareList));
                toast(getString(R.string.smb_share_added));
            });
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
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
            addRow("..", null, true, () -> load(parentOf(path)));
        }
        for (SmbEntry entry : sorted) {
            String summary = entry.directory ? null : formatSize(entry.size);
            addRow(entry.name, summary, entry.directory, () -> {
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

    private void addRow(CharSequence title, CharSequence summary, boolean chevron, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_browser, container, false);
        ((TextView) row.findViewById(R.id.setting_title)).setText(title);
        TextView summaryView = row.findViewById(R.id.setting_summary);
        if (summary == null) {
            summaryView.setVisibility(View.GONE);
        } else {
            summaryView.setText(summary);
        }
        row.findViewById(R.id.setting_chevron)
                .setVisibility(chevron ? View.VISIBLE : View.INVISIBLE);
        row.setOnClickListener(v -> action.run());
        addDivider();
        container.addView(row);
    }

    /** 先补分隔再加行：最后一行下面不会留下多余的发丝线，卡片底部保持干净。 */
    private void addDivider() {
        if (container.getChildCount() == 0) {
            return;
        }
        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, height);
        params.setMarginStart(Math.round(16 * getResources().getDisplayMetrics().density));
        container.addView(divider, params);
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
        closeInBackground(takeConnection());
        synchronized (clientLock) {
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

    /** 连接只在后台线程建立，且不在 clientLock 里做网络 I/O，避免阻塞主线程。 */
    private SmbConnection client() throws IOException {
        SmbConnection current;
        synchronized (clientLock) {
            current = connection;
        }
        if (current != null) {
            return current;
        }
        SmbConnection created = new SmbConnection(host);
        try {
            created.connect();
        } catch (IOException | RuntimeException e) {
            created.close();
            throw e;
        }
        synchronized (clientLock) {
            if (connection == null) {
                connection = created;
                treeId = -1;
                treeShare = null;
                return created;
            }
            created.close();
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

    /** srvsvc 管道被拒绝时抛出的都是 SMB/RPC 术语，界面上换成可读的提示。 */
    private static boolean looksLikeEnumDenied(String detail) {
        return detail.startsWith("bind") || detail.startsWith("srvsvc")
                || detail.startsWith("enum") || detail.startsWith("fault");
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
