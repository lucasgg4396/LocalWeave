package com.lucas.localweave;

import android.content.Intent;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.lucas.localweave.lan.DiscoveredHost;
import com.lucas.localweave.lan.LanDiscovery;
import com.lucas.localweave.lan.NetUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 局域网设备列表：广播发现 + 端口扫描，点击即可浏览对方的共享目录。 */
public class LanBrowseActivity extends BaseActivity {
    private static final int MENU_REFRESH = 1;

    private TextView statusView;
    private LinearLayout container;
    private int scanToken;
    private boolean scanned;
    private List<String> selfAddresses = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.lan_title);
        setContentView(R.layout.activity_lan);
        statusView = findViewById(R.id.lan_status);
        container = findViewById(R.id.lan_container);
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
            row.setOnClickListener(v -> startActivity(
                    RemoteBrowserActivity.intent(this, host.name, host.address, host.port)));
        } else {
            summary.setText(getString(R.string.lan_not_sharing, host.address));
        }
        container.addView(row);
        View divider = new View(this);
        divider.setBackgroundResource(R.color.divider);
        int height = Math.max(1, Math.round(getResources().getDisplayMetrics().density * 0.5f));
        container.addView(divider, new LinearLayout.LayoutParams(-1, height));
    }
}
