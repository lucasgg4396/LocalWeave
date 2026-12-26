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
import java.util.List;
import java.util.Locale;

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
        if (selfAddresses.contains(address)) {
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
        smbContainer.addView(row);
        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        smbContainer.addView(divider, new LinearLayout.LayoutParams(-1, height));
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
        container.addView(row);
        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        container.addView(divider, new LinearLayout.LayoutParams(-1, height));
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
        for (int i = 0; i < container.getChildCount(); i++) {
            View row = container.getChildAt(i);
            if (!address.equals(row.getTag())) {
                continue;
            }
            if (i + 1 < container.getChildCount()) {
                container.removeViewAt(i + 1);
            }
            container.removeViewAt(i);
            break;
        }
        int count = countHosts();
        statusView.setText(count == 0
                ? getString(R.string.lan_none) : getString(R.string.lan_found, count));
    }
}
