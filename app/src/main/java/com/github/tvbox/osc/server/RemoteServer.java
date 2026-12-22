package com.github.tvbox.osc.server;

import com.lcstudio.commonsurport.L;
import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Environment;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.cast.CastProxyManager;
import com.github.tvbox.osc.cast.CastRemoteReceiver;
import com.github.tvbox.osc.event.ServerEvent;
import com.github.tvbox.osc.util.FileUtils;
import com.github.tvbox.osc.util.OkGoHelper;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.studio.osc.R;

import org.greenrobot.eventbus.EventBus;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Comparator;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import fi.iki.elonen.NanoHTTPD;

/**
 * @author pj567
 * @date :2021/1/5
 * @description:
 */
public class RemoteServer extends NanoHTTPD {
    private Context mContext;
    public static int serverPort = 9978;
    private boolean isStarted = false;
    private DataReceiver mDataReceiver;
    private ArrayList<RequestProcess> getRequestList = new ArrayList<>();
    private ArrayList<RequestProcess> postRequestList = new ArrayList<>();

    public RemoteServer(int port, Context context) {
        super(port);
        mContext = context;
        addGetRequestProcess();
        addPostRequestProcess();
    }

    private void addGetRequestProcess() {
        getRequestList.add(new RawRequestProcess(this.mContext, "/", R.raw.index, NanoHTTPD.MIME_HTML));
        getRequestList.add(new RawRequestProcess(this.mContext, "/index.html", R.raw.index, NanoHTTPD.MIME_HTML));
        getRequestList.add(new RawRequestProcess(this.mContext, "/style.css", R.raw.style, "text/css"));
        getRequestList.add(new RawRequestProcess(this.mContext, "/ui.css", R.raw.ui, "text/css"));
        getRequestList.add(new RawRequestProcess(this.mContext, "/jquery.js", R.raw.jquery, "application/x-javascript"));
        getRequestList.add(new RawRequestProcess(this.mContext, "/script.js", R.raw.script, "application/x-javascript"));
        getRequestList.add(new RawRequestProcess(this.mContext, "/favicon.ico", R.drawable.app_icon, "image/x-icon"));
    }

    private void addPostRequestProcess() {
        postRequestList.add(new InputRequestProcess(this));
    }

    @Override
    public void start(int timeout, boolean daemon) throws IOException {
        isStarted = true;
        super.start(timeout, daemon);
        EventBus.getDefault().post(new ServerEvent(ServerEvent.SERVER_SUCCESS));
    }

    @Override
    public void stop() {
        super.stop();
        isStarted = false;
    }

    @Override
    public Response serve(IHTTPSession session) {
        EventBus.getDefault().post(new ServerEvent(ServerEvent.SERVER_CONNECTION));
        if (!session.getUri().isEmpty()) {
            String fileName = session.getUri().trim();
            if (fileName.indexOf('?') >= 0) {
                fileName = fileName.substring(0, fileName.indexOf('?'));
            }
            if (session.getMethod() == Method.GET) {
                for (RequestProcess process : getRequestList) {
                    if (process.isRequest(session, fileName)) {
                        return process.doResponse(session, fileName, session.getParms(), null);
                    }
                }
                if (fileName.equals("/cast/stream")) {
                    return CastProxyManager.handleStreamRequest(session, session.getParms());
                } else if (fileName.equals("/cast/status")) {
                    return createJSONResponse(NanoHTTPD.Response.Status.OK, CastRemoteReceiver.buildStatusJson(mContext));
                } else if (fileName.equals("/proxy") || fileName.startsWith("/proxy/")) {
                    return handleProxyRequest(session, fileName, session.getParms(), null);
                } else if (fileName.startsWith("/file/")) {
                    try {
                        String f = fileName.substring(6);
                        File rootDir = Environment.getExternalStorageDirectory();
                        File localFile = new File(rootDir, f);
                        if (!isPathSafe(rootDir, localFile)) {
                            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.FORBIDDEN, NanoHTTPD.MIME_PLAINTEXT, "Forbidden");
                        }
                        if (localFile.exists()) {
                            if (localFile.isFile()) {
                                return NanoHTTPD.newChunkedResponse(NanoHTTPD.Response.Status.OK, "application/octet-stream", new FileInputStream(localFile));
                            } else {
                                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, fileList(rootDir.getAbsolutePath(), f));
                            }
                        } else {
                            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, NanoHTTPD.MIME_PLAINTEXT, "File not found!");
                        }
                    } catch (Throwable th) {
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, NanoHTTPD.MIME_PLAINTEXT, th.getMessage());
                    }
                } else if (fileName.equals("/dns-query")) {
                    String name = session.getParms().get("name");
                    byte[] rs = null;
                    try {
                        rs = OkGoHelper.dnsOverHttps.lookupHttpsForwardSync(name);
                    } catch (Throwable th) {
                        rs = new byte[0];
                    }
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "application/dns-message", new ByteArrayInputStream(rs), rs.length);
                }
            } else if (session.getMethod() == Method.POST) {
                Map<String, String> files = new HashMap<String, String>();
                try {
                    if (session.getHeaders().containsKey("content-type")) {
                        String hd = session.getHeaders().get("content-type");
                        if (hd != null) {
                            // cuke: 修正中文乱码问题
                            if (hd.toLowerCase().contains("multipart/form-data") && !hd.toLowerCase().contains("charset=")) {
                                Matcher matcher = Pattern.compile("[ |\t]*(boundary[ |\t]*=[ |\t]*['|\"]?[^\"^'^;^,]*['|\"]?)", Pattern.CASE_INSENSITIVE).matcher(hd);
                                String boundary = matcher.find() ? matcher.group(1) : null;
                                if (boundary != null) {
                                    session.getHeaders().put("content-type", "multipart/form-data; charset=utf-8; " + boundary);
                                }
                            }
                        }
                    }
                    session.parseBody(files);
                } catch (IOException IOExc) {
                    return createPlainTextResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "SERVER INTERNAL ERROR: IOException: " + IOExc.getMessage());
                } catch (NanoHTTPD.ResponseException rex) {
                    return createPlainTextResponse(rex.getStatus(), rex.getMessage());
                }
                for (RequestProcess process : postRequestList) {
                    if (process.isRequest(session, fileName)) {
                        return process.doResponse(session, fileName, session.getParms(), files);
                    }
                }
                if (fileName.equals("/cast/play")) {
                    boolean ok = CastRemoteReceiver.handlePlayRequest(mContext, files.get("postData"));
                    return createJSONResponse(ok ? NanoHTTPD.Response.Status.OK : NanoHTTPD.Response.Status.BAD_REQUEST,
                            ok ? "{\"ok\":true}" : "{\"ok\":false}");
                }
                if (fileName.equals("/cast/control")) {
                    boolean ok = CastRemoteReceiver.handleControlRequest(mContext, files.get("postData"));
                    return createJSONResponse(ok ? NanoHTTPD.Response.Status.OK : NanoHTTPD.Response.Status.BAD_REQUEST,
                            ok ? "{\"ok\":true}" : "{\"ok\":false}");
                }
                if (fileName.equals("/proxy") || fileName.startsWith("/proxy/")) {
                    return handleProxyRequest(session, fileName, session.getParms(), files);
                }
                try {
                    Map<String, String> params = session.getParms();
                    File rootDir = Environment.getExternalStorageDirectory();
                    if (fileName.equals("/upload")) {
                        String path = params.get("path");
                        if (path == null) path = "";
                        File targetDir = new File(rootDir, path);
                        if (!isPathSafe(rootDir, targetDir)) {
                            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.FORBIDDEN, NanoHTTPD.MIME_PLAINTEXT, "Forbidden");
                        }
                        for (String k : files.keySet()) {
                            if (k.startsWith("files-")) {
                                String fn = params.get(k);
                                String tmpFile = files.get(k);
                                File tmp = new File(tmpFile);
                                File file = new File(targetDir, fn);
                                if (!isPathSafe(rootDir, file)) {
                                    continue;
                                }
                                if (file.exists())
                                    file.delete();
                                if (tmp.exists()) {
                                    if (fn.toLowerCase().endsWith(".zip")) {
                                        unzip(tmp, targetDir.getAbsolutePath());
                                    } else {
                                        FileUtils.copyFile(tmp, file);
                                    }
                                }
                                if (tmp.exists())
                                    tmp.delete();
                            }
                        }
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "OK");
                    } else if (fileName.equals("/newFolder")) {
                        String path = params.get("path");
                        String name = params.get("name");
                        if (path == null) path = "";
                        if (name == null) name = "";
                        File targetDir = new File(rootDir, path);
                        File file = new File(targetDir, name);
                        if (!isPathSafe(rootDir, file)) {
                            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.FORBIDDEN, NanoHTTPD.MIME_PLAINTEXT, "Forbidden");
                        }
                        if (!file.exists()) {
                            file.mkdirs();
                            File flag = new File(file, ".tvbox_folder");
                            if (!flag.exists())
                                flag.createNewFile();
                        }
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "OK");
                    } else if (fileName.equals("/delFolder")) {
                        String path = params.get("path");
                        if (path == null) path = "";
                        File file = new File(rootDir, path);
                        if (!isPathSafe(rootDir, file) || file.getCanonicalPath().equals(rootDir.getCanonicalPath())) {
                            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.FORBIDDEN, NanoHTTPD.MIME_PLAINTEXT, "Forbidden");
                        }
                        if (file.exists()) {
                            FileUtils.recursiveDelete(file);
                        }
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "OK");
                    } else if (fileName.equals("/delFile")) {
                        String path = params.get("path");
                        if (path == null) path = "";
                        File file = new File(rootDir, path);
                        if (!isPathSafe(rootDir, file) || file.getCanonicalPath().equals(rootDir.getCanonicalPath())) {
                            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.FORBIDDEN, NanoHTTPD.MIME_PLAINTEXT, "Forbidden");
                        }
                        if (file.exists()) {
                            file.delete();
                        }
                        return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "OK");
                    }
                } catch (Throwable th) {
                    return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "OK");
                }
            }
        }
        //default page: index.html
        return getRequestList.get(0).doResponse(session, "", null, null);
    }

    private Response handleProxyRequest(IHTTPSession session, String fileName,
                                        Map<String, String> rawParams, Map<String, String> files) {
        try {
            Map<String, String> params = new HashMap<>();
            Map<String, String> reqHeaders = session.getHeaders();
            if (reqHeaders != null) {
                for (Map.Entry<String, String> entry : reqHeaders.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        params.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            if (rawParams != null) {
                for (Map.Entry<String, String> entry : rawParams.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        params.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            if (files != null && files.containsKey("postData") && files.get("postData") != null) {
                params.put("postData", files.get("postData"));
            }
            if (fileName.startsWith("/proxy/") && !params.containsKey("url")) {
                params.put("url", fileName.substring(7));
            }
            if (!params.containsKey("method") && session.getMethod() != null) {
                params.put("method", session.getMethod().name());
            }
            if (!params.containsKey("header") && reqHeaders != null && !reqHeaders.isEmpty()) {
                JsonObject headerJson = new JsonObject();
                for (Map.Entry<String, String> entry : reqHeaders.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        headerJson.addProperty(entry.getKey(), entry.getValue());
                    }
                }
                params.put("header", headerJson.toString());
            }
            if (!params.containsKey("do") && !params.containsKey("url") && !params.containsKey("site")) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, NanoHTTPD.MIME_PLAINTEXT, "404");
            }
            Object[] rs = ApiConfig.getInstance().proxyLocal(params);
            if (rs == null || rs.length < 3) {
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND, NanoHTTPD.MIME_PLAINTEXT, "404");
            }
            int code = rs[0] instanceof Number ? ((Number) rs[0]).intValue() : 200;
            String mime = rs[1] != null ? String.valueOf(rs[1]) : NanoHTTPD.MIME_PLAINTEXT;
            InputStream stream = null;
            if (rs[2] instanceof InputStream) {
                stream = (InputStream) rs[2];
            } else if (rs[2] instanceof byte[]) {
                stream = new ByteArrayInputStream((byte[]) rs[2]);
            } else if (rs[2] != null) {
                stream = new ByteArrayInputStream(String.valueOf(rs[2]).getBytes("UTF-8"));
            }
            NanoHTTPD.Response.Status status = NanoHTTPD.Response.Status.lookup(code);
            if (status == null) {
                status = code >= 400 ? NanoHTTPD.Response.Status.INTERNAL_ERROR : NanoHTTPD.Response.Status.OK;
            }
            Response response = stream != null
                    ? NanoHTTPD.newChunkedResponse(status, mime, stream)
                    : NanoHTTPD.newFixedLengthResponse(status, mime, "");
            if (rs.length > 3 && rs[3] instanceof Map) {
                Map<?, ?> headers = (Map<?, ?>) rs[3];
                for (Map.Entry<?, ?> entry : headers.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        response.addHeader(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                    }
                }
            }
            return response;
        } catch (Throwable th) {
            L.e("handleProxyRequest " + th.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, NanoHTTPD.MIME_PLAINTEXT, "500");
        }
    }

    public void setDataReceiver(DataReceiver receiver) {
        mDataReceiver = receiver;
    }

    public DataReceiver getDataReceiver() {
        return mDataReceiver;
    }

    public boolean isStarting() {
        return isStarted;
    }

    public String getServerAddress() {
        if (!isStarted) return "";
        String ipAddress = getLocalIPAddress(mContext);
        return ipAddress.isEmpty() ? "" : "http://" + ipAddress + ":" + RemoteServer.serverPort + "/";
    }

    public String getLoadAddress() {
        return "http://127.0.0.1:" + RemoteServer.serverPort + "/";
    }

    public static Response createPlainTextResponse(Response.IStatus status, String text) {
        return newFixedLengthResponse(status, NanoHTTPD.MIME_PLAINTEXT, text);
    }

    public static Response createJSONResponse(Response.IStatus status, String text) {
        return newFixedLengthResponse(status, "application/json", text);
    }

    public static String getLocalIPAddress(Context context) {
        try {
            WifiManager wifiManager = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo wifiInfo = wifiManager == null ? null : wifiManager.getConnectionInfo();
            int ipAddress = wifiInfo == null ? 0 : wifiInfo.getIpAddress();
            if (ipAddress != 0) {
                InetAddress address = InetAddress.getByAddress(new byte[]{(byte) ipAddress,
                        (byte) (ipAddress >> 8), (byte) (ipAddress >> 16), (byte) (ipAddress >> 24)});
                if (isUsableLanAddress(address)) return address.getHostAddress();
            }
        } catch (IOException | SecurityException e) {
            L.e(e);
        }

        String fallback = "";
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface network = interfaces.nextElement();
                if (!network.isUp() || network.isLoopback() || network.isPointToPoint()) continue;
                Enumeration<InetAddress> addresses = network.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (!isUsableLanAddress(address)) continue;
                    if (address.isSiteLocalAddress()) return address.getHostAddress();
                    if (fallback.isEmpty()) fallback = address.getHostAddress();
                }
            }
        } catch (SocketException | SecurityException e) {
            L.e(e);
        }
        return fallback;
    }

    private static boolean isUsableLanAddress(InetAddress address) {
        return address instanceof Inet4Address && !address.isAnyLocalAddress()
                && !address.isLoopbackAddress() && !address.isLinkLocalAddress()
                && !address.isMulticastAddress();
    }

    String fileTime(long time, String fmt) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(time);
        Date date = calendar.getTime();
        SimpleDateFormat sdf = new SimpleDateFormat(fmt);
        return sdf.format(date);
    }

    String fileList(String root, String path) {
        File file = new File(root + "/" + path);
        File[] list = file.listFiles();
        JsonObject info = new JsonObject();
        info.addProperty("remote", getServerAddress().replace("http://", "clan://"));
        info.addProperty("del", 0);
        if (path.isEmpty()) {
            info.addProperty("parent", ".");
        } else {
            info.addProperty("parent", file.getParentFile().getAbsolutePath().replace(root + "/", "").replace(root, ""));
        }
        if (list == null || list.length == 0) {
            info.add("files", new JsonArray());
            return info.toString();
        }
        Arrays.sort(list, new Comparator<File>() {
            @Override
            public int compare(File o1, File o2) {
                if (o1.isDirectory() && o2.isFile()) return -1;
                return o1.isFile() && o2.isDirectory() ? 1 : o1.getName().compareTo(o2.getName());
            }
        });
        JsonArray result = new JsonArray();
        for (File f : list) {
            if (f.getName().startsWith(".")) {
                if (f.getName().equals(".tvbox_folder")) {
                    info.addProperty("del", 1);
                }
                continue;
            }
            JsonObject fileObj = new JsonObject();
            fileObj.addProperty("name", f.getName());
            fileObj.addProperty("path", f.getAbsolutePath().replace(root + "/", ""));
            fileObj.addProperty("time", fileTime(f.lastModified(), "yyyy/MM/dd aHH:mm:ss"));
            fileObj.addProperty("dir", f.isDirectory() ? 1 : 0);
            result.add(fileObj);
        }
        info.add("files", result);
        return info.toString();
    }

    private boolean isPathSafe(File rootDir, File targetFile) {
        try {
            String rootPath = rootDir.getCanonicalPath();
            String targetPath = targetFile.getCanonicalPath();
            return targetPath.equals(rootPath) || targetPath.startsWith(rootPath + File.separator);
        } catch (Throwable th) {
            return false;
        }
    }

    void unzip(File zipFilePath, String destDirectory) throws Throwable {
        File destDir = new File(destDirectory);
        if (!destDir.exists()) {
            destDir.mkdirs();
        }
        try (ZipFile zip = new ZipFile(zipFilePath)) {
            Enumeration<ZipEntry> iter = (Enumeration<ZipEntry>) zip.entries();
            while (iter.hasMoreElements()) {
                ZipEntry entry = iter.nextElement();
                File targetFile = new File(destDir, entry.getName());
                if (!isPathSafe(destDir, targetFile)) {
                    continue; // 防范 Zip Slip 跨目录穿越攻击
                }
                if (!entry.isDirectory()) {
                    try (InputStream is = zip.getInputStream(entry)) {
                        extractFile(is, targetFile.getAbsolutePath());
                    }
                } else {
                    if (!targetFile.exists())
                        targetFile.mkdirs();
                    File flag = new File(targetFile, ".tvbox_folder");
                    if (!flag.exists())
                        flag.createNewFile();
                }
            }
        }
    }

    void extractFile(InputStream inputStream, String destFilePath) throws Throwable {
        File dst = new File(destFilePath);
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        if (dst.exists())
            dst.delete();
        try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(destFilePath))) {
            byte[] bytesIn = new byte[8192];
            int len = inputStream.read(bytesIn);
            while (len > 0) {
                bos.write(bytesIn, 0, len);
                len = inputStream.read(bytesIn);
            }
        }
    }

}
