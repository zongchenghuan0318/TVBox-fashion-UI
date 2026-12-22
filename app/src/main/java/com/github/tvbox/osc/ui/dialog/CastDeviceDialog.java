package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.cast.CastDevice;
import com.github.tvbox.osc.cast.CastDiscovery;
import com.studio.osc.R;

import java.util.ArrayList;
import java.util.List;

/**
 * 双模投屏设备选择弹窗：同步列出「Z影视接力（置顶推荐）」与标准 DLNA 电视/盒子。
 */
public class CastDeviceDialog extends BaseDialog {
    public interface OnDeviceSelectListener {
        void onDeviceSelected(CastDevice device);
    }

    private final OnDeviceSelectListener listener;
    private CastDiscovery discovery;
    private DeviceAdapter adapter;
    private TextView tvStatus;
    private ProgressBar pbScanning;
    private TextView tvEmpty;
    private RecyclerView rvDevices;

    public CastDeviceDialog(@NonNull Context context, OnDeviceSelectListener listener) {
        super(context);
        this.listener = listener;
        setContentView(R.layout.dialog_cast_device);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        tvStatus = findViewById(R.id.tvCastScanStatus);
        pbScanning = findViewById(R.id.pbCastScanning);
        tvEmpty = findViewById(R.id.tvCastEmpty);
        rvDevices = findViewById(R.id.rvCastDevices);

        adapter = new DeviceAdapter();
        rvDevices.setLayoutManager(new LinearLayoutManager(getContext()));
        rvDevices.setAdapter(adapter);
        adapter.setOnItemClickListener((adp, view, position) -> {
            CastDevice dev = adapter.getItem(position);
            if (dev != null) {
                if (discovery != null) discovery.cancel();
                dismiss();
                if (listener != null) listener.onDeviceSelected(dev);
            }
        });

        View btnRescan = findViewById(R.id.btnCastRescan);
        if (btnRescan != null) btnRescan.setOnClickListener(v -> startScan());
        View btnCancel = findViewById(R.id.btnCastCancel);
        if (btnCancel != null) btnCancel.setOnClickListener(v -> dismiss());

        setOnDismissListener(d -> {
            if (discovery != null) discovery.cancel();
        });
        startScan();
    }

    private void startScan() {
        if (discovery != null) discovery.cancel();
        discovery = new CastDiscovery(getContext());
        if (pbScanning != null) pbScanning.setVisibility(View.VISIBLE);
        if (tvEmpty != null) tvEmpty.setVisibility(View.GONE);
        if (tvStatus != null) tvStatus.setText("正在搜索局域网内的 Z影视 与 DLNA 设备…");
        adapter.setNewData(new ArrayList<>());

        discovery.start(new CastDiscovery.Listener() {
            @Override
            public void onDevicesChanged(List<CastDevice> devices) {
                if (!isShowing()) return;
                adapter.setNewData(new ArrayList<>(devices));
                if (tvEmpty != null) tvEmpty.setVisibility(devices.isEmpty() ? View.VISIBLE : View.GONE);
                if (tvStatus != null) tvStatus.setText("正在搜索… 已发现 " + devices.size() + " 台设备");
            }

            @Override
            public void onScanFinished(List<CastDevice> devices) {
                if (!isShowing()) return;
                if (pbScanning != null) pbScanning.setVisibility(View.GONE);
                adapter.setNewData(new ArrayList<>(devices));
                if (devices.isEmpty()) {
                    if (tvEmpty != null) tvEmpty.setVisibility(View.VISIBLE);
                    if (tvStatus != null) tvStatus.setText("未发现可投屏设备");
                } else {
                    if (tvEmpty != null) tvEmpty.setVisibility(View.GONE);
                    if (tvStatus != null) tvStatus.setText("已发现 " + devices.size() + " 台设备 · 点击即可投屏");
                }
            }
        });
    }

    private static final class DeviceAdapter extends BaseQuickAdapter<CastDevice, BaseViewHolder> {
        DeviceAdapter() {
            super(R.layout.item_cast_device, new ArrayList<>());
        }

        @Override
        protected void convert(BaseViewHolder helper, CastDevice item) {
            helper.setText(R.id.tvCastDeviceName, item.name);
            helper.setText(R.id.tvCastDeviceHost, item.host);
            TextView badge = helper.getView(R.id.tvCastDeviceBadge);
            if (item.isZMovie()) {
                badge.setText("Z影视接力 · 推荐");
                badge.setTextColor(ContextCompat.getColor(mContext, R.color.settings_success));
            } else {
                badge.setText("DLNA");
                badge.setTextColor(ContextCompat.getColor(mContext, R.color.settings_text_secondary));
            }
        }
    }
}