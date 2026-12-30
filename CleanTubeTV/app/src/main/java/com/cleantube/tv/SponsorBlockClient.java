package com.cleantube.tv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Minimal SponsorBlock API client using a single background thread and small LRU cache.
 */
public final class SponsorBlockClient {

    public interface Callback {
        void onSegmentsLoaded(String videoId, String jsonArray);
    }

    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final String ENDPOINT =
        "https://sponsor.ajay.app/api/skipSegments?categories="
        + "%5B%22sponsor%22,%22selfpromo%22,%22interaction%22,%22intro%22,%22outro%22,%22music_offtopic%22%5D"
        + "&videoID=";

    private static final int MAX_CACHE = 40;
    private final Map<String, String> cache = new LinkedHashMap<String, String>(MAX_CACHE, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_CACHE;
        }
    };

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public void fetch(String videoId, Callback callback) {
        if (videoId == null || !VIDEO_ID_PATTERN.matcher(videoId).matches()) {
            return;
        }
        String cached;
        synchronized (cache) {
            cached = cache.get(videoId);
        }
        if (cached != null) {
            callback.onSegmentsLoaded(videoId, cached);
            return;
        }

        executor.execute(() -> {
            String result = "[]";
            HttpURLConnection conn = null;
            try {
                URL url = new URL(ENDPOINT + videoId);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(4500);
                conn.setRequestProperty("User-Agent", "CleanTubeTV/1.0");

                int code = conn.getResponseCode();
                if (code == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            sb.append(line);
                        }
                    }
                    // Normalize to compact array: [{start, end, category}]
                    JSONArray raw = new JSONArray(sb.toString());
                    JSONArray compact = new JSONArray();
                    for (int i = 0; i < raw.length(); i++) {
                        JSONObject item = raw.optJSONObject(i);
                        if (item == null) continue;
                        JSONArray seg = item.optJSONArray("segment");
                        if (seg == null || seg.length() < 2) continue;
                        JSONObject out = new JSONObject();
                        out.put("start", seg.optDouble(0, -1));
                        out.put("end", seg.optDouble(1, -1));
                        out.put("category", item.optString("category", "sponsor"));
                        compact.put(out);
                    }
                    result = compact.toString();
                }
            } catch (Exception ignored) {
                // Network failure or 404 (no segments): cache empty only on 404
                if (conn != null) {
                    try {
                        if (conn.getResponseCode() == 404) {
                            result = "[]";
                        }
                    } catch (Exception ignored2) {}
                }
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }

            synchronized (cache) {
                cache.put(videoId, result);
            }
            callback.onSegmentsLoaded(videoId, result);
        });
    }

    public void shutdown() {
        executor.shutdownNow();
    }
}
