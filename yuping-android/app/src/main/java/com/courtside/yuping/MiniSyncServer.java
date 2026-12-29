package com.courtside.yuping;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.regex.*;

/** 极简同步服务：GET /state?room= 、POST /push 、GET / 。
 *  不解析业务 JSON，只按房间保存每台手机推上来的原始报文，客户端自己合并。 */
public class MiniSyncServer {
    private ServerSocket socket;
    private Thread thread;
    private volatile boolean running = false;
    private final File store;
    private final Map<String, List<String>> rooms = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> claims = new LinkedHashMap<>();
    private final Map<String, Integer> hostCourts = new LinkedHashMap<>();
    private final Map<String, String> passwords = new LinkedHashMap<>();
    private final Object lock = new Object();

    public MiniSyncServer(File dir) {
        store = new File(dir, "sync-data.txt");
        load();
    }

    private void load() {
        if (!store.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(store), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                int t = line.indexOf('\t');
                if (t <= 0) continue;
                String room = line.substring(0, t);
                String body = line.substring(t + 1);
                List<String> l = rooms.get(room);
                if (l == null) { l = new ArrayList<>(); rooms.put(room, l); }
                l.add(body);
                if (l.size() > 500) l.remove(0);
                if (body.contains("\"role\":\"host\"")) {
                    String pw = strOf(body, "password");
                    if (!pw.isEmpty()) passwords.put(room, pw);
                }
            }
        } catch (Exception ignored) {}
    }

    public synchronized int start(int port) throws IOException {
        if (running) return socket.getLocalPort();
        socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(port));
        running = true;
        thread = new Thread(new Runnable() { public void run() { loop(); } });
        thread.setDaemon(true);
        thread.start();
        return socket.getLocalPort();
    }

    public synchronized void stop() {
        running = false;
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        socket = null;
    }

    public boolean isRunning() { return running; }

    private void loop() {
        while (running) {
            Socket c = null;
            try {
                c = socket.accept();
                final Socket fc = c;
                c = null;
                new Thread(new Runnable() { public void run() {
                    try { handle(fc); } catch (Exception ignored) {}
                    try { fc.close(); } catch (Exception ignored) {}
                } }).start();
            } catch (Exception e) {
                // 单次请求出错不影响服务
            } finally {
                try { if (c != null) c.close(); } catch (Exception ignored) {}
            }
        }
    }

    private void handle(Socket c) throws IOException {
        c.setSoTimeout(15000);
        InputStream raw = new BufferedInputStream(c.getInputStream());
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int ch;
        while ((ch = raw.read()) >= 0) {
            head.write(ch);
            byte[] hb = head.toByteArray();
            int n2 = hb.length;
            if (n2 >= 4 && hb[n2 - 4] == 13 && hb[n2 - 3] == 10 && hb[n2 - 2] == 13 && hb[n2 - 1] == 10) break;
            if (n2 > 16384) break;
        }
        String headers = head.toString("UTF-8");
        String[] hLines = headers.split("\r\n");
        String reqLine = hLines.length > 0 ? hLines[0] : "";
        int len = 0;
        for (int i = 1; i < hLines.length; i++) {
            int k = hLines[i].indexOf(':');
            if (k > 0 && hLines[i].substring(0, k).trim().equalsIgnoreCase("content-length")) {
                try { len = Integer.parseInt(hLines[i].substring(k + 1).trim()); } catch (Exception ignored) {}
            }
        }
        // 赛程包（整份 session）远大于 64KB，旧版截断后副机解析失败 → 表现为「副机收不到赛程」
        if (len < 0) len = 0;
        if (len > 8 * 1024 * 1024) {
            respond(c, 413, "application/json; charset=utf-8", "{\"error\":\"too large\"}", true);
            return;
        }
        byte[] bb = new byte[len];
        int got = 0;
        while (got < bb.length) {
            int r = raw.read(bb, got, bb.length - got);
            if (r < 0) break;
            got += r;
        }
        String body = got > 0 ? new String(bb, 0, got, "UTF-8") : "";

        String[] parts = reqLine.split(" ");
        if (parts.length < 2) return;
        String method = parts[0];
        String path = parts[1];

        if ("OPTIONS".equals(method)) { respond(c, 204, "text/plain", "", true); return; }

        if ("GET".equals(method) && path.startsWith("/state")) {
            String room = query(path, "room");
            String json = stateJson(room);
            respond(c, 200, "application/json; charset=utf-8", json, true);
            return;
        }
        if ("POST".equals(method) && path.startsWith("/claim")) {
            String room = roomOf(body);
            String dev = strOf(body, "device");
            if (room.isEmpty() || dev.isEmpty()) { respond(c, 400, "application/json", "{\"error\":\"room/device required\"}", true); return; }
            String role = strOf(body, "role");
            int court = intOf(body, "court");
            int total = intOf(body, "courtCount");
            if (total <= 0) total = 2;
            total = Math.max(1, Math.min(6, total));
            String pwIn = strOf(body, "password");
            int outCourt;
            boolean passOk = true;
            int hostCourtOut = 0;
            synchronized (lock) {
                if (!"host".equals(role) && !rooms.containsKey(room) && !claims.containsKey(room)) {
                    respond(c, 403, "application/json; charset=utf-8", "{\"ok\":false,\"error\":\"room\"}", true);
                    return;
                }
                Map<String, Integer> cm = claims.get(room);
                if (cm == null) { cm = new LinkedHashMap<>(); claims.put(room, cm); }
                if ("host".equals(role)) {
                    int hc = (court >= 1 && court <= total) ? court : 1;
                    hostCourts.put(room, hc);
                    cm.put(dev, hc);
                    if (!pwIn.isEmpty()) passwords.put(room, pwIn);
                } else {
                    String need = passwords.get(room);
                    if (need != null && !need.isEmpty() && !need.equals(pwIn)) passOk = false;
                }
                hostCourtOut = hostCourts.containsKey(room) ? hostCourts.get(room) : 0;
                if (passOk && !"host".equals(role)) {
                    int start = hostCourtOut > 0 ? Math.min(total, hostCourtOut + 1) : Math.min(total, 2);
                    int pick = start;
                    for (int q = start; q <= total; q++) {
                        boolean usedByOther = false;
                        for (Map.Entry<String, Integer> en : cm.entrySet()) {
                            if (!en.getKey().equals(dev) && en.getValue() != null && en.getValue() == q) { usedByOther = true; break; }
                        }
                        if (!usedByOther) { pick = q; break; }
                    }
                    cm.put(dev, pick);
                }
                Integer cc = cm.get(dev);
                outCourt = cc == null ? (hostCourtOut > 0 ? Math.min(total, hostCourtOut + 1) : 1) : cc;
            }
            if (!passOk) {
                respond(c, 403, "application/json; charset=utf-8", "{\"ok\":false,\"error\":\"password\",\"auth\":\"bad\"}", true);
                return;
            }
            respond(c, 200, "application/json; charset=utf-8",
                    "{\"ok\":true,\"auth\":\"ok\",\"needPass\":" + (passwords.containsKey(room) && !passwords.get(room).isEmpty()) +
                    ",\"court\":" + outCourt + ",\"hostCourt\":" + hostCourtOut + "}", true);
            return;
        }
        if ("POST".equals(method) && path.startsWith("/push")) {
            String room = roomOf(body);
            if (room.isEmpty()) { respond(c, 400, "application/json", "{\"error\":\"room required\"}", true); return; }
            String clean = body.replace("\r", "").replace("\n", " ");
            synchronized (lock) {
                String roleP = strOf(body, "role");
                String pwP = strOf(body, "password");
                if ("host".equals(roleP) && !pwP.isEmpty()) passwords.put(room, pwP);
                if ("host".equals(roleP)) {
                    int hcP = intOf(body, "hostCourt");
                    if (hcP > 0) hostCourts.put(room, hcP);
                }
                List<String> l = rooms.get(room);
                if (l == null) { l = new ArrayList<>(); rooms.put(room, l); }
                l.add(clean);
                if (l.size() > 500) l.remove(0);
                append(room, clean);
            }
            respond(c, 200, "application/json; charset=utf-8", "{\"ok\":true}", true);
            return;
        }
        if ("GET".equals(method) && "/".equals(path)) {
            respond(c, 200, "text/html; charset=utf-8",
                    "<meta charset=\"utf-8\"><body style=\"font-family:sans-serif;padding:20px\">羽乒云记分 · 本机服务运行中<br>房间：" + escape(rooms.keySet().toString()) + "</body>", true);
            return;
        }
        respond(c, 404, "application/json", "{\"error\":\"not found\"}", true);
    }

    private String stateJson(String room) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"room\":\"").append(js(room)).append("\",\"rev\":");
        List<String> l;
        synchronized (lock) { l = rooms.get(room); }
        if (l == null) l = new ArrayList<>();
        sb.append(l.size());
        synchronized (lock) {
            String pw = passwords.get(room);
            sb.append(",\"needPass\":").append(pw != null && !pw.isEmpty());
            sb.append(",\"hostCourt\":").append(hostCourts.containsKey(room) ? hostCourts.get(room) : 0);
        }
        sb.append(",\"pushes\":[");
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(l.get(i));
        }
        sb.append("]}");
        return sb.toString();
    }

    private void append(String room, String body) {
        try (FileWriter w = new FileWriter(store, true)) {
            w.write(room + "\t" + body + "\n");
        } catch (Exception ignored) {}
    }

    private static String strOf(String body, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(body);
        return m.find() ? m.group(1) : "";
    }

    private static int intOf(String body, String key) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(\\d+)").matcher(body);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private static String roomOf(String body) {
        Matcher m = Pattern.compile("\"room\"\\s*:\\s*\"([^\"]*)\"").matcher(body);
        return m.find() ? m.group(1) : "";
    }

    private static String query(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return "";
        for (String kv : path.substring(q + 1).split("&")) {
            int e = kv.indexOf('=');
            if (e > 0 && key.equals(kv.substring(0, e))) {
                try { return URLDecoder.decode(kv.substring(e + 1), "UTF-8"); } catch (Exception x) { return kv.substring(e + 1); }
            }
        }
        return "";
    }

    private static String js(String s) { return s.replace("\\", "\\\\").replace("\"", "\\\""); }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static void respond(Socket c, int code, String type, String body, boolean cors) throws IOException {
        byte[] b = body.getBytes("UTF-8");
        OutputStream out = c.getOutputStream();
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(code).append(" OK\r\n");
        h.append("Content-Type: ").append(type).append("\r\n");
        h.append("Content-Length: ").append(b.length).append("\r\n");
        h.append("Connection: close\r\n");
        if (cors) {
            h.append("Access-Control-Allow-Origin: *\r\n");
            h.append("Access-Control-Allow-Methods: GET,POST,OPTIONS\r\n");
            h.append("Access-Control-Allow-Headers: Content-Type\r\n");
        }
        h.append("\r\n");
        out.write(h.toString().getBytes("UTF-8"));
        out.write(b);
        out.flush();
    }
}
