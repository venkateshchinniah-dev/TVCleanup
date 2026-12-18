package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class GoldRateFetcher {
    private static final String PREFS_NAME = "gold_rate_cache";
    private static final String KEY_RATE = "cached_rate";
    private static final String KEY_SUCCESS_TIME = "last_success_ms";
    private static final String KEY_ATTEMPT_TIME = "last_attempt_ms";

    private static final long SUCCESS_INTERVAL_MS = 2 * 60 * 60 * 1000L; // 2 hours
    private static final long RETRY_INTERVAL_MS = 15 * 60 * 1000L;       // 15 mins

    private static final Pattern PATTERN = Pattern.compile(
            "22\\s*KT/1g[^0-9]{1,20}([0-9,]+)",
            Pattern.CASE_INSENSITIVE
    );

    private static volatile boolean sFetching = false;

    private GoldRateFetcher() {}

    static boolean isStick(String greetingName) {
        if (greetingName != null && greetingName.toUpperCase(Locale.ROOT).contains("STICK")) {
            return true;
        }
        String model = Build.MODEL != null ? Build.MODEL.toUpperCase(Locale.ROOT) : "";
        String product = Build.PRODUCT != null ? Build.PRODUCT.toLowerCase(Locale.ROOT) : "";
        String device = Build.DEVICE != null ? Build.DEVICE.toLowerCase(Locale.ROOT) : "";
        return model.contains("STICK") || model.contains("AESP0")
                || product.contains("aquaman") || device.contains("aquaman");
    }

    static String getCachedRate(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getString(KEY_RATE, "13,385");
    }

    static String getGoldGreeting(Context ctx, String greetingName) {
        String rate = getCachedRate(ctx);
        if (rate == null || rate.isEmpty()) {
            rate = "13,385";
        }
        if (isStick(greetingName)) {
            return "MI TV STICK \u00B7 GOLD 22K: \u20B9" + rate;
        } else {
            return "GOLD 22K: \u20B9" + rate + " / GRAM";
        }
    }

    static void checkAndUpdate(Activity activity, Runnable onUpdated) {
        if (sFetching || activity == null || activity.isFinishing()) return;

        SharedPreferences sp = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long lastSuccess = sp.getLong(KEY_SUCCESS_TIME, 0);
        long lastAttempt = sp.getLong(KEY_ATTEMPT_TIME, 0);
        long now = System.currentTimeMillis();

        if (now - lastSuccess < SUCCESS_INTERVAL_MS && lastSuccess > 0) {
            return;
        }
        if (now - lastAttempt < RETRY_INTERVAL_MS && lastAttempt > 0) {
            return;
        }

        sFetching = true;
        sp.edit().putLong(KEY_ATTEMPT_TIME, now).apply();

        new Thread(() -> {
            try {
                String fetched = fetchFromGrt();
                android.util.Log.i("TvHomeGold", "Gold rate fetched from GRT: " + fetched);
                if (fetched != null && !fetched.isEmpty()) {
                    sp.edit()
                            .putString(KEY_RATE, fetched)
                            .putLong(KEY_SUCCESS_TIME, System.currentTimeMillis())
                            .apply();
                    if (onUpdated != null && !activity.isFinishing()) {
                        activity.runOnUiThread(onUpdated);
                    }
                }
            } catch (Throwable t) {
                android.util.Log.e("TvHomeGold", "Error fetching gold rate", t);
            } finally {
                sFetching = false;
            }
        }).start();
    }

    private static String fetchFromGrt() {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://www.grtjewels.com/");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }

            try (InputStream in = conn.getInputStream();
                 InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                StringBuilder sb = new StringBuilder(100000);
                char[] buf = new char[8192];
                int n;
                int totalRead = 0;
                while ((n = reader.read(buf)) != -1) {
                    sb.append(buf, 0, n);
                    totalRead += n;
                    Matcher m = PATTERN.matcher(sb);
                    if (m.find()) {
                        String rawDigits = m.group(1).replace(",", "").trim();
                        try {
                            int val = Integer.parseInt(rawDigits);
                            return String.format(Locale.US, "%,d", val);
                        } catch (NumberFormatException e) {
                            return rawDigits;
                        }
                    }
                    if (totalRead > 200000) {
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return null;
    }
}
