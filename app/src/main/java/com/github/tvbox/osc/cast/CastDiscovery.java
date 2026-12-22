package com.github.tvbox.osc.cast;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import com.github.tvbox.osc.server.RemoteServer;
import com.github.tvbox.osc.util.AppExecutors;
import com.lcstudio.commonsurport.L;
import com.lzy.okgo.OkGo;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 双模投屏设备发现：同时扫描局域网内「Z影视」设备（UDP 9979，置顶优先）和标准 DLNA 电视/盒子（SSDP 1900）。
 */
public final class CastDiscovery {
    public interface Listener {
        void onDevicesChanged(List<CastDevice> devices);
        void onScanFinished(List<CastDevice> devices);
    }

    private static final int SCAN_DURATION_MS = 3200;
    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final Map<String, CastDevice> discovered = new LinkedHashMap<>();
    private final Set<String> fetchedLocations = Collections.newSetFromMap(new ConcurrentHashMap<>());

    public CastDiscovery(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public void start(Listener listener) {
        cancelled.set(false);
        synchronized (discovered) {
            discovered.clear();
        }
        fetchedLocations.clear();
        final String selfIp = RemoteServer.getLocalIPAddress(appContext);

        AppExecutors.io().execute(() -> {
            WifiManager.MulticastLock multicastLock = acquireMulticastLock();
            try {
                Thread zmovieThread = new Thread(() -> discoverZMovieDevices(selfIp, listener), "CastDiscover-ZMovie");
                Thread dlnaThread = new Thread(() -> discoverDlnaDevices(selfIp, listener), "CastDiscover-DLNA");
                zmovieThread.start();
                dlnaThread.start();
                zmovieThread.join(SCAN_DURATION_MS + 1000L);
                dlnaThread.join(SCAN_DURATION_MS + 1000L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                releaseMulticastLock(multicastLock);
                if (!cancelled.get() && listener != null) {
                    List<CastDevice> snapshot = snapshotDevices();
                    mainHandler.post(() -> {
                        if (!cancelled.get()) {
                            listener.onScanFinished(snapshot);
                        }
                    });
                }
            }
        });
    }

    public void cancel() {
        cancelled.set(true);
    }

    private void discoverZMovieDevices(String selfIp, Listener listener) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(400);
            byte[] req = CastProtocolUtil.ZMOVIE_DISCOVER_MAGIC.getBytes(StandardCharsets.UTF_8);

            // 连续发送两次广播降低局域网丢包率
            for (int attempt = 0; attempt < 2 && !cancelled.get(); attempt++) {
                try {
                    socket.send(new DatagramPacket(req, req.length,
                            InetAddress.getByName("255.255.255.255"), CastProtocolUtil.ZMOVIE_DISCOVERY_PORT));
                } catch (Throwable ignored) {
                }
                if (selfIp != null && selfIp.contains(".")) {
                    String subnetBroadcast = selfIp.substring(0, selfIp.lastIndexOf('.') + 1) + "255";
                    try {
                        socket.send(new DatagramPacket(req, req.length,
                                InetAddress.getByName(subnetBroadcast), CastProtocolUtil.ZMOVIE_DISCOVERY_PORT));
                    } catch (Throwable ignored) {
                    }
                }
                long until = System.currentTimeMillis() + (attempt == 0 ? 1200L : 1800L);
                byte[] buf = new byte[1024];
                while (!cancelled.get() && System.currentTimeMillis() < until) {
                    try {
                        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                        socket.receive(pkt);
                        String text = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8);
                        String senderHost = pkt.getAddress() == null ? "" : pkt.getAddress().getHostAddress();
                        CastDevice device = CastProtocolUtil.parseZMovieAnnounce(text, senderHost);
                        if (device != null && !isSelf(device.host, selfIp)) {
                            addDevice(device, listener);
                        }
                    } catch (SocketTimeoutException ignored) {
                    }
                }
            }
        } catch (Throwable th) {
            L.w("CastDiscovery ZMovie 扫描异常: " + th.getMessage());
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void discoverDlnaDevices(String selfIp, Listener listener) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(0));
            socket.setSoTimeout(400);
            byte[] searchBytes = CastProtocolUtil.buildSsdpSearchPacket().getBytes(StandardCharsets.UTF_8);
            InetAddress ssdpGroup = InetAddress.getByName("239.255.255.250");

            for (int attempt = 0; attempt < 2 && !cancelled.get(); attempt++) {
                try {
                    socket.send(new DatagramPacket(searchBytes, searchBytes.length, ssdpGroup, 1900));
                } catch (Throwable ignored) {
                }
                long until = System.currentTimeMillis() + (attempt == 0 ? 1400L : 1600L);
                byte[] buf = new byte[2048];
                while (!cancelled.get() && System.currentTimeMillis() < until) {
                    try {
                        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                        socket.receive(pkt);
                        String raw = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8);
                        Map<String, String> headers = CastProtocolUtil.parseSsdpHeaders(raw);
                        String location = headers.get("location");
                        if (location != null && !location.isEmpty() && fetchedLocations.add(location)) {
                            String host = CastProtocolUtil.extractHost(location);
                            if (!isSelf(host, selfIp)) {
                                fetchDlnaDescriptionAsync(location, listener);
                            }
                        }
                    } catch (SocketTimeoutException ignored) {
                    }
                }
            }
        } catch (Throwable th) {
            L.w("CastDiscovery DLNA 扫描异常: " + th.getMessage());
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void fetchDlnaDescriptionAsync(String locationUrl, Listener listener) {
        AppExecutors.io().execute(() -> {
            if (cancelled.get()) return;
            try {
                OkHttpClient client = OkGo.getInstance().getOkHttpClient().newBuilder()
                        .connectTimeout(2500, TimeUnit.MILLISECONDS)
                        .readTimeout(2500, TimeUnit.MILLISECONDS)
                        .build();
                Request req = new Request.Builder().url(locationUrl).get().build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) return;
                    String xml = resp.body().string();
                    CastDevice device = CastProtocolUtil.parseDlnaDescription(locationUrl, xml);
                    if (device != null) {
                        addDevice(device, listener);
                    }
                }
            } catch (Throwable ignored) {
            }
        });
    }

    private void addDevice(CastDevice device, Listener listener) {
        if (device == null || cancelled.get()) return;
        synchronized (discovered) {
            discovered.put(device.id, device);
        }
        if (listener != null) {
            List<CastDevice> snapshot = snapshotDevices();
            mainHandler.post(() -> {
                if (!cancelled.get()) {
                    listener.onDevicesChanged(snapshot);
                }
            });
        }
    }

    private List<CastDevice> snapshotDevices() {
        List<CastDevice> list;
        synchronized (discovered) {
            list = new ArrayList<>(discovered.values());
        }
        // Z影视同应用接力设备永远置顶，其余按名称排序
        Collections.sort(list, (a, b) -> {
            if (a.isZMovie() != b.isZMovie()) return a.isZMovie() ? -1 : 1;
            return a.name.compareToIgnoreCase(b.name);
        });
        return list;
    }

    private static boolean isSelf(String host, String selfIp) {
        return host != null && !host.isEmpty() && host.equals(selfIp);
    }

    private WifiManager.MulticastLock acquireMulticastLock() {
        try {
            WifiManager wm = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                WifiManager.MulticastLock lock = wm.createMulticastLock("ZMovieCastDiscovery");
                lock.setReferenceCounted(false);
                lock.acquire();
                return lock;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void releaseMulticastLock(WifiManager.MulticastLock lock) {
        if (lock == null) return;
        try {
            if (lock.isHeld()) lock.release();
        } catch (Throwable ignored) {
        }
    }
}