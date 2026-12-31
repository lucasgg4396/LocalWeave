package com.lucas.localweave;

import android.content.Intent;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.lucas.localweave.lan.DiscoveredHost;
import com.lucas.localweave.lan.LanDiscovery;
import com.lucas.localweave.lan.NetUtils;
import com.lucas.localweave.smb.SmbDiscovery;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 局域网设备列表：SMB 电脑共享 + 广播发现/端口扫描，点击即可浏览对方的共享目录。 */
public class LanBrowseActivity extends BaseActivity {
    private static final int MENU_REFRESH = 1;
    private static final int REQUEST_BROWSE = 1;

    private TextView statusView;
    private TextView smbStatusView;
    private LinearLayout container;
    private LinearLayout smbContainer;
    private int scanToken;
    private boolean scanned;
    private List<String> selfAddresses = new ArrayList<>();
    /** 两个分组各自已列出的地址，用来避免同一台设备在「电脑共享」和「FTP 设备」里重复出现。 */
    private final Set<String> smbAddresses = new HashSet<>();
    private final Set<String> ftpAddresses = new HashSet<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.lan_title);
        setContentView(R.layout.activity_lan);
        statusView = findViewById(R.id.lan_status);
        smbStatusView = findViewById(R.id.lan_smb_status);
        container = findViewById(R.id.lan_container);
        smbContainer = findViewById(R.id.lan_smb_container);
        bindHiddenToggle();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!scanned) {
            scanned = true;
            scan();
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_REFRESH, 0, R.string.lan_refresh)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_REFRESH) {
            scan();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void scan() {
        final int token = ++scanToken;
        selfAddresses = NetUtils.ipv4Addresses();
        statusView.setText(R.string.lan_scanning);
        container.removeAllViews();
        smbContainer.removeAllViews();
        smbAddresses.clear();
        ftpAddresses.clear();
        smbStatusView.setText(R.string.lan_smb_scanning);
        scanSmb(token);
        LanDiscovery.scan(new LanDiscovery.ScanCallback() {
            @Override
            public void onHost(DiscoveredHost host) {
                runOnUiThread(() -> {
                    if (token == scanToken) {
                        addHost(host);
                    }
                });
            }

            @Override
            public void onComplete(List<DiscoveredHost> hosts) {
                runOnUiThread(() -> {
                    if (token != scanToken) {
                        return;
                    }
                    if (container.getChildCount() == 0) {
                        statusView.setText(R.string.lan_none);
                    } else {
                        statusView.setText(getString(R.string.lan_found, countHosts()));
                    }
                });
            }
        });
    }

    /** SMB 扫描独立于 FTP 发现，结果单独放在「电脑共享」区块。 */
    private void scanSmb(final int token) {
        SmbDiscovery.scan(new SmbDiscovery.ScanCallback() {
            @Override
            public void onHost(String address, String name) {
                runOnUiThread(() -> {
                    if (token == scanToken) {
                        addSmbHost(address, name);
                    }
                });
            }

            @Override
            public void onComplete() {
                runOnUiThread(() -> {
                    if (token != scanToken) {
                        return;
                    }
                    int count = countSmbHosts();
                    smbStatusView.setText(count == 0
                            ? getString(R.string.lan_smb_none)
                            : getString(R.string.lan_smb_found, count));
                });
            }
        });
    }

    private void addSmbHost(String address, String name) {
        if (selfAddresses.contains(address) || ftpAddresses.contains(address)) {
            // 同一台设备已被判为 FTP / LocalWeave 设备时不再重复出现在「电脑共享」组里。
            return;
        }
        String title = name == null || name.isEmpty() ? address : name;
        View row = getLayoutInflater().inflate(R.layout.item_setting, smbContainer, false);
        row.setTag(address);
        ((TextView) row.findViewById(R.id.setting_title)).setText(title);
        ((TextView) row.findViewById(R.id.setting_summary)).setText(
                getString(R.string.lan_smb_summary, address));
        row.findViewById(R.id.setting_chevron).setVisibility(View.VISIBLE);
        row.setOnClickListener(v -> startActivity(
                SmbBrowserActivity.intent(this, title, address)));
        insertRow(smbContainer, row);
        smbAddresses.add(address);
    }

    /**
     * 行前永远先补一条左缩进的发丝线：卡片内首行与上方状态文字之间也用它分隔，
     * 且线与代码生成的其它分隔同粗细，不会出现一粗一细的错位观感。
     */
    private void insertRow(LinearLayout parent, View row) {
        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, height);
        params.setMarginStart(Math.round(16 * getResources().getDisplayMetrics().density));
        parent.addView(divider, params);
        parent.addView(row);
    }

    /** 移除某台设备的行，连带它相邻的那条发丝线，避免留下断开的空行或孤立分隔。 */
    private void removeRow(LinearLayout parent, String address) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!address.equals(child.getTag())) {
                continue;
            }
            parent.removeViewAt(i);
            if (i < parent.getChildCount() && parent.getChildAt(i).getTag() == null) {
                parent.removeViewAt(i);
            } else if (i > 0 && parent.getChildAt(i - 1).getTag() == null) {
                parent.removeViewAt(i - 1);
            }
            return;
        }
    }

    private int countSmbHosts() {
        int count = 0;
        for (int i = 0; i < smbContainer.getChildCount(); i++) {
            if (smbContainer.getChildAt(i).getTag() != null) {
                count++;
            }
        }
        return count;
    }

    private int countHosts() {
        int count = 0;
        for (int i = 0; i < container.getChildCount(); i++) {
            if (container.getChildAt(i).getTag() != null) {
                count++;
            }
        }
        return count;
    }

    private void addHost(DiscoveredHost host) {
        if (selfAddresses.contains(host.address)) {
            return;
        }
        View row = getLayoutInflater().inflate(R.layout.item_setting, container, false);
        row.setTag(host.address);
        ((TextView) row.findViewById(R.id.setting_title)).setText(host.name);
        TextView summary = row.findViewById(R.id.setting_summary);
        String source = getString(host.localWeave
                ? R.string.lan_source_localweave : R.string.lan_source_ftp);
        if (host.sharing) {
            summary.setText(String.format(Locale.US, "%s:%d · %s", host.address, host.port, source));
            row.findViewById(R.id.setting_chevron).setVisibility(View.VISIBLE);
            row.setOnClickListener(v -> startActivityForResult(
                    RemoteBrowserActivity.intent(this, host.name, host.address, host.port),
                    REQUEST_BROWSE));
        } else {
            summary.setText(getString(R.string.lan_not_sharing, host.address));
        }
        // 同一台设备若先被 SMB 扫描列进「电脑共享」，这里改为只保留在 FTP 设备一组。
        ftpAddresses.add(host.address);
        if (smbAddresses.remove(host.address)) {
            removeRow(smbContainer, host.address);
            smbStatusView.setText(getString(R.string.lan_smb_found, countSmbHosts()));
        }
        insertRow(container, row);
    }

    /** 「展示隐藏文件」是全局偏好，放在 FTP 设备区块标题行右侧，只作用于进入目录后的列表。 */
    private void bindHiddenToggle() {
        AppSettings settings = LocalWeaveApp.get().settings();
        Switch toggle = findViewById(R.id.lan_hidden_switch);
        toggle.setChecked(settings.isShowHiddenFiles());
        toggle.setOnCheckedChangeListener((button, checked) ->
                settings.setShowHiddenFiles(checked));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_BROWSE || resultCode != RESULT_OK || data == null) {
            return;
        }
        String address = data.getStringExtra(RemoteBrowserActivity.EXTRA_UNREACHABLE_HOST);
        if (address != null) {
            removeHost(address);
        }
    }

    /** 对方已经连不上：直接从列表去掉，不必等一次全量重扫；下次点重新搜索时仍按原逻辑发现。 */
    private void removeHost(String address) {
        removeRow(container, address);
        ftpAddresses.remove(address);
        int count = countHosts();
        statusView.setText(count == 0
                ? getString(R.string.lan_none) : getString(R.string.lan_found, count));
    }
}
