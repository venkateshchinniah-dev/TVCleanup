package com.tvguard.youtubelock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Lightweight LAN HTTP & UDP discovery client for the TrueNAS YouTube Guard WebApp. */
final class RemoteClient {
    static final int DEFAULT_HTTP_PORT = 8765;
    static final int DISCOVERY_UDP_PORT = 8766;
    private static final String DISCOVERY_MAGIC = "YTG_DISCOVER_V1";
    private static final int HTTP_CONNECT_TIMEOUT_MS = 3500;
    private static final int HTTP_READ_TIMEOUT_MS = 4500;

    static final class DiscoveredServer {
        final String name;
        final String url;

        DiscoveredServer(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    static final class RemoteCommand {
        final String id;
        final String action;
        final int minutes;
        final boolean enabled;
        final String by;

        RemoteCommand(String id, String action, int minutes, boolean enabled, String by) {
            this.id = id;
            this.action = action;
            this.minutes = minutes;
            this.enabled = enabled;
            this.by = by;
        }
    }

    static final class PairResult {
        final boolean ok;
        final String status; // "pending", "paired", "rejected", "error"
        final String deviceToken;
        final String serverName;
        final String error;

        PairResult(boolean ok, String status, String deviceToken, String serverName, String error) {
            this.ok = ok;
            this.status = status;
            this.deviceToken = deviceToken;
            this.serverName = serverName;
            this.error = error;
        }
    }

    static final class SyncResult {
        final boolean ok;
        final boolean unauthorized;
        final String error;
        final List<RemoteCommand> commands;

        SyncResult(boolean ok, boolean unauthorized, String error, List<RemoteCommand> commands) {
            this.ok = ok;
            this.unauthorized = unauthorized;
            this.error = error;
            this.commands = commands;
        }
    }

    private RemoteClient() {}

    static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "http://" + s;
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        try {
            URI uri = URI.create(s);
            if (uri.getPort() == -1 && "http".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null) {
                String path = uri.getRawPath() == null ? "" : uri.getRawPath();
                s = "http://" + uri.getHost() + ":" + DEFAULT_HTTP_PORT + path;
            }
        } catch (IllegalArgumentException ignored) {
            // Keep raw normalized string so caller gets standard HTTP error if malformed
        }
        return s;
    }

    static List<DiscoveredServer> discoverServers(int timeoutMs) {
        Map<String, DiscoveredServer> found = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.setSoTimeout(350);
            byte[] probe = DISCOVERY_MAGIC.getBytes(StandardCharsets.UTF_8);

            List<InetAddress> targets = new ArrayList<>();
            targets.add(InetAddress.getByName("255.255.255.255"));
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces != null) {
                while (ifaces.hasMoreElements()) {
                    NetworkInterface nif = ifaces.nextElement();
                    if (!nif.isUp() || nif.isLoopback()) continue;
                    for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                        InetAddress bcast = ia.getBroadcast();
                        if (bcast != null && !targets.contains(bcast)) {
                            targets.add(bcast);
                        }
                    }
                }
            }

            for (InetAddress target : targets) {
                try {
                    socket.send(new DatagramPacket(probe, probe.length, target, DISCOVERY_UDP_PORT));
                } catch (IOException ignored) {
                    // Best-effort per interface
                }
            }

            long deadline = System.currentTimeMillis() + Math.max(500, timeoutMs);
            byte[] buf = new byte[1024];
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(pkt);
                    String body = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), StandardCharsets.UTF_8);
                    JSONObject obj = new JSONObject(body);
                    if (!"youtube-guard-web".equals(obj.optString("service"))) continue;
                    int port = obj.optInt("port", DEFAULT_HTTP_PORT);
                    String name = obj.optString("name", "TrueNAS YouTube Guard");
                    String host = pkt.getAddress().getHostAddress();
                    String url = String.format(Locale.US, "http://%s:%d", host, port);
                    found.put(url, new DiscoveredServer(name, url));
                } catch (SocketTimeoutException ignored) {
                    // Keep listening until deadline
                } catch (JSONException ignored) {
                    // Ignore non-matching packets
                }
            }
        } catch (IOException ignored) {
            // Return whatever was discovered
        }
        return new ArrayList<>(found.values());
    }

    static PairResult requestPairing(String baseUrl, String deviceId, String deviceName, String pairCode) {
        try {
            JSONObject body = new JSONObject();
            body.put("device_id", deviceId);
            body.put("device_name", deviceName);
            body.put("pair_code", pairCode);
            HttpResp resp = postJson(baseUrl + "/api/tv/pair", null, body);
            if (resp.code >= 200 && resp.code < 300) {
                JSONObject obj = new JSONObject(resp.body);
                return new PairResult(
                        true,
                        obj.optString("status", "pending"),
                        obj.optString("device_token", ""),
                        obj.optString("server_name", ""),
                        null);
            }
            return new PairResult(false, "error", "", "", extractError(resp));
        } catch (Exception e) {
            return new PairResult(false, "error", "", "", friendlyError(e));
        }
    }

    static PairResult pollPairingStatus(String baseUrl, String deviceId, String pairCode) {
        try {
            String query = "device_id=" + URLEncoder.encode(deviceId, "UTF-8")
                    + "&pair_code=" + URLEncoder.encode(pairCode, "UTF-8");
            HttpResp resp = getJson(baseUrl + "/api/tv/pair/status?" + query);
            if (resp.code >= 200 && resp.code < 300) {
                JSONObject obj = new JSONObject(resp.body);
                return new PairResult(
                        true,
                        obj.optString("status", "pending"),
                        obj.optString("device_token", ""),
                        obj.optString("server_name", ""),
                        null);
            }
            return new PairResult(false, "error", "", "", extractError(resp));
        } catch (Exception e) {
            return new PairResult(false, "error", "", "", friendlyError(e));
        }
    }

    static SyncResult syncState(String baseUrl, String deviceToken, JSONObject payload) {
        try {
            HttpResp resp = postJson(baseUrl + "/api/tv/sync", deviceToken, payload);
            if (resp.code == 401 || resp.code == 403) {
                return new SyncResult(false, true, "Device unpaired or token invalid", Collections.emptyList());
            }
            if (resp.code < 200 || resp.code >= 300) {
                return new SyncResult(false, false, extractError(resp), Collections.emptyList());
            }
            JSONObject obj = new JSONObject(resp.body);
            JSONArray arr = obj.optJSONArray("commands");
            List<RemoteCommand> cmds = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject c = arr.optJSONObject(i);
                    if (c == null) continue;
                    cmds.add(new RemoteCommand(
                            c.optString("id", ""),
                            c.optString("action", ""),
                            c.optInt("minutes", 0),
                            c.optBoolean("enabled", true),
                            c.optString("by", "WebApp")));
                }
            }
            return new SyncResult(true, false, null, cmds);
        } catch (Exception e) {
            return new SyncResult(false, false, friendlyError(e), Collections.emptyList());
        }
    }

    private static HttpResp getJson(String urlStr) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(HTTP_CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(HTTP_READ_TIMEOUT_MS);
        conn.setRequestProperty("Accept", "application/json");
        return readResponse(conn);
    }

    private static HttpResp postJson(String urlStr, String bearerToken, JSONObject body) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(HTTP_CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(HTTP_READ_TIMEOUT_MS);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Accept", "application/json");
        if (bearerToken != null && !bearerToken.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        }
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(bytes.length);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
        return readResponse(conn);
    }

    private static HttpResp readResponse(HttpURLConnection conn) throws IOException {
        try {
            int code = conn.getResponseCode();
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String body = stream == null ? "" : readAll(stream);
            return new HttpResp(code, body);
        } finally {
            conn.disconnect();
        }
    }

    private static String readAll(InputStream is) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private static String extractError(HttpResp resp) {
        try {
            JSONObject obj = new JSONObject(resp.body);
            String msg = obj.optString("error", "");
            if (!msg.isEmpty()) return msg;
        } catch (JSONException ignored) {
            // Fall through to status code
        }
        return "HTTP " + resp.code;
    }

    private static String friendlyError(Exception e) {
        String msg = e.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            return e.getClass().getSimpleName();
        }
        return msg;
    }

    private static final class HttpResp {
        final int code;
        final String body;

        HttpResp(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }
}
