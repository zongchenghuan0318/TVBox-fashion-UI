package com.github.tvbox.osc.cast;

import android.content.Context;
import android.os.Build;

import com.github.tvbox.osc.server.ControlManager;
import com.lcstudio.commonsurport.L;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/**
 * Z影视同应用接力发现应答器（UDP 9979）：运行在电视/手机端，收到局域网搜索包后回传本机设备名与 9978 服务地址。
 */
public final class ZMovieCastResponder {
    private static volatile boolean running = false;
    private static DatagramSocket activeSocket;
    private static Thread workerThread;

    private ZMovieCastResponder() {
    }

    public static synchronized void start(Context context) {
        if (running) return;
        final Context appContext = context.getApplicationContext();
        running = true;
        workerThread = new Thread(() -> runLoop(appContext), "ZMovieCastResponder");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    public static synchronized void stop() {
        running = false;
        if (activeSocket != null) {
            try {
                activeSocket.close();
            } catch (Throwable ignored) {
            }
            activeSocket = null;
        }
    }

    private static void runLoop(Context appContext) {
        try {
            DatagramSocket socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(CastProtocolUtil.ZMOVIE_DISCOVERY_PORT));
            activeSocket = socket;
            byte[] buf = new byte[512];
            while (running && !socket.isClosed()) {
                try {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    socket.receive(pkt);
                    String msg = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8).trim();
                    if (!CastProtocolUtil.ZMOVIE_DISCOVER_MAGIC.equals(msg)) continue;
                    String addr = ControlManager.get().getAddress(false);
                    if (addr == null || addr.trim().isEmpty()) continue;
                    String name = buildDeviceDisplayName();
                    byte[] reply = CastProtocolUtil.buildZMovieAnnounce(name, addr).getBytes(StandardCharsets.UTF_8);
                    socket.send(new DatagramPacket(reply, reply.length, pkt.getAddress(), pkt.getPort()));
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable th) {
            L.w("ZMovieCastResponder 启动失败: " + th.getMessage());
        } finally {
            running = false;
        }
    }

    private static String buildDeviceDisplayName() {
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        if (model.isEmpty()) return "Z影视";
        return "Z影视 · " + model;
    }
}