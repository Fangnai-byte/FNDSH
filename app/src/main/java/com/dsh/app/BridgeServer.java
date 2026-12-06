package com.dsh.app;

import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 127.0.0.1:3090 的小桥，只服务 dsh-status-overlay 插件：
 *
 *   GET /app/overlay?kind=line|tool|done|clear&session=..&text=..
 *   GET /app/plugins?loaded=..&failed=..&pending=..
 *
 * 都要求 X-Token 头与启动时写进容器的 /root/.dsh/.bridge_token 一致。
 * 返回体是纯文本，插件只认 OK / NO_PERMISSION / DISABLED / SKIP_REASONING。
 */
public final class BridgeServer {
    /** 壁纸所在目录（App files 目录）。 */
    static java.io.File wallpaperDir;
    private static final String TAG = "DSHApp";
    static final int PORT = 3090;

    public interface Handler {
        /** @return 给插件的纯文本应答 */
        String onOverlay(String kind, String session, String text);

        void onPluginStates(String loaded, String failed, String pending);
    }

    private final Handler handler;
    private final String token;
    private ServerSocket server;
    private Thread thread;

    BridgeServer(Handler handler, String token) {
        this.handler = handler;
        this.token = token;
    }

    void start() {
        if (thread != null) return;
        thread = new Thread(this::loop, "bridge-3090");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
        server = null;
        thread = null;
    }

    private void loop() {
        try {
            server = new ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"));
            Log.i(TAG, "桥已监听 127.0.0.1:" + PORT);
        } catch (IOException e) {
            Log.w(TAG, "3090 起不来（可能被占用）: " + e);
            return;
        }
        while (server != null && !server.isClosed()) {
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(3000);
                serve(socket);
            } catch (IOException e) {
                if (server == null || server.isClosed()) return;
            }
        }
    }

    private void serve(Socket socket) throws IOException {
        InputStream in = socket.getInputStream();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String requestLine = reader.readLine();
        if (requestLine == null) return;
        Map<String, String> headers = new HashMap<>();
        String line;
        while ((line = reader.readLine()) != null && !line.isEmpty()) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                headers.put(line.substring(0, colon).trim().toLowerCase(), line.substring(colon + 1).trim());
            }
        }

        String[] parts = requestLine.split(" ");
        if (parts.length < 2) return;
        String target = parts[1];
        int q = target.indexOf('?');
        String path = q < 0 ? target : target.substring(0, q);
        Map<String, String> query = q < 0 ? new LinkedHashMap<>() : parseQuery(target.substring(q + 1));

        // 壁纸走单独路由：CSS 里 url(...) 带不了自定义头，只能靠回环地址 + 随机名
        if ("/app/wallpaper.jpg".equals(path)) {
            String t = query.get("t");
            if (t == null || !token.equals(t)) {   // 必须带 ?t=<bridge token>
                socket.getOutputStream().write(("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                return;
            }
            java.io.File wp = new java.io.File(wallpaperDir, "wallpaper.jpg");
            if (!wp.isFile()) {
                socket.getOutputStream().write(("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                return;
            }
            byte[] img = java.nio.file.Files.readAllBytes(wp.toPath());
            String head = "HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "Content-Length: " + img.length + "\r\nConnection: close\r\n\r\n";
            OutputStream o = socket.getOutputStream();
            o.write(head.getBytes(StandardCharsets.UTF_8));
            o.write(img);
            o.flush();
            return;
        }

        String body;
        int status = 200;
        if (!token.equals(headers.getOrDefault("x-token", ""))) {
            status = 403;
            body = "FORBIDDEN";
        } else if ("/app/overlay".equals(path)) {
            body = handler.onOverlay(query.getOrDefault("kind", "line"),
                    query.getOrDefault("session", ""), query.getOrDefault("text", ""));
        } else if ("/app/plugins".equals(path)) {
            handler.onPluginStates(query.getOrDefault("loaded", ""),
                    query.getOrDefault("failed", ""), query.getOrDefault("pending", ""));
            body = "OK";
        } else {
            status = 404;
            body = "NOT_FOUND";
        }

        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + " " + (status == 200 ? "OK" : "ERR") + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + payload.length + "\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = socket.getOutputStream();
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(payload);
        out.flush();
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            String v = eq < 0 ? "" : pair.substring(eq + 1);
            try {
                map.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
            } catch (Exception e) {
                map.put(k, v);
            }
        }
        return map;
    }

    static String readToken(java.io.File file) {
        if (!file.isFile()) return null;
        try (InputStream in = new java.io.FileInputStream(file)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[256];
            int n;
            while ((n = in.read(chunk)) > 0) buffer.write(chunk, 0, n);
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return null;
        }
    }
}
