package com.tvguard.youtubelock;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Persistent configuration and timer state for YouTube Guard. */
final class GuardStore {
    private static final String PREFS_NAME = "youtube_guard_prefs";
    private static final String KEY_PIN_HASH = "pin_hash";
    private static final String KEY_PIN_SALT = "pin_salt";
    private static final String KEY_PIN_TYPE = "pin_type";
    private static final String KEY_STEALTH_KEYPAD = "stealth_keypad";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_LOCKED = "locked";
    private static final String KEY_LIMIT_MIN = "limit_minutes";
    private static final String KEY_SESSION_LIMIT_MIN = "session_limit_minutes";
    private static final String KEY_PROMPT_TIMEOUT_SEC = "prompt_timeout_sec";
    private static final String KEY_WATCHED_MS = "watched_ms";
    private static final String KEY_WATCHED_PACKAGES = "watched_packages";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEY_DEVICE_NAME = "device_name";
    private static final String KEY_REMOTE_URL = "remote_url";
    private static final String KEY_DEVICE_TOKEN = "device_token";
    private static final String KEY_LAST_SYNC_MS = "last_sync_ms";
    private static final String KEY_LAST_SYNC_ERROR = "last_sync_error";

    static final String PIN_TYPE_NUMERIC = "numeric";
    static final String PIN_TYPE_DPAD = "dpad";
    static final int DEFAULT_LIMIT_MINUTES = 30;
    static final int DEFAULT_PROMPT_TIMEOUT_SEC = 45;
    static final Set<String> DEFAULT_PACKAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "com.google.android.youtube.tv",
            "org.smarttube.stable"
    )));

    private final SharedPreferences prefs;

    GuardStore(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    boolean hasPin() {
        return prefs.getString(KEY_PIN_HASH, null) != null;
    }

    String getPinType() {
        return prefs.getString(KEY_PIN_TYPE, PIN_TYPE_NUMERIC);
    }

    boolean isDpadPin() {
        return PIN_TYPE_DPAD.equals(getPinType());
    }

    boolean isStealthKeypad() {
        return prefs.getBoolean(KEY_STEALTH_KEYPAD, "MiTV-AXFU0".equals(Build.MODEL));
    }

    void setStealthKeypad(boolean stealth) {
        prefs.edit().putBoolean(KEY_STEALTH_KEYPAD, stealth).apply();
    }

    void setPin(String pin) {
        setPin(pin, PIN_TYPE_NUMERIC);
    }

    void setPin(String pin, String type) {
        byte[] saltBytes = new byte[16];
        new SecureRandom().nextBytes(saltBytes);
        String salt = toHex(saltBytes);
        String hash = hashPin(salt, pin);
        prefs.edit()
                .putString(KEY_PIN_SALT, salt)
                .putString(KEY_PIN_HASH, hash)
                .putString(KEY_PIN_TYPE, type)
                .apply();
    }

    boolean verifyPin(String pin) {
        if (pin == null) return false;
        String salt = prefs.getString(KEY_PIN_SALT, null);
        String expected = prefs.getString(KEY_PIN_HASH, null);
        if (salt == null || expected == null) return false;
        String actual = hashPin(salt, pin);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    boolean isEnabled() {
        return prefs.getBoolean(KEY_ENABLED, true);
    }

    void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    boolean isLocked() {
        return prefs.getBoolean(KEY_LOCKED, false);
    }

    void setLocked(boolean locked) {
        prefs.edit().putBoolean(KEY_LOCKED, locked).apply();
    }

    int getLimitMinutes() {
        return prefs.getInt(KEY_LIMIT_MIN, DEFAULT_LIMIT_MINUTES);
    }

    void setLimitMinutes(int minutes) {
        prefs.edit().putInt(KEY_LIMIT_MIN, Math.max(1, minutes)).apply();
    }

    int getSessionLimitMinutes() {
        return prefs.getInt(KEY_SESSION_LIMIT_MIN, 0);
    }

    int getEffectiveLimitMinutes() {
        int session = getSessionLimitMinutes();
        return session > 0 ? session : getLimitMinutes();
    }

    long getLimitMs() {
        return getEffectiveLimitMinutes() * 60_000L;
    }

    int getPromptTimeoutSec() {
        return prefs.getInt(KEY_PROMPT_TIMEOUT_SEC, DEFAULT_PROMPT_TIMEOUT_SEC);
    }

    void setPromptTimeoutSec(int seconds) {
        prefs.edit().putInt(KEY_PROMPT_TIMEOUT_SEC, Math.max(10, seconds)).apply();
    }

    long getWatchedMs() {
        return Math.max(0L, prefs.getLong(KEY_WATCHED_MS, 0L));
    }

    void setWatchedMs(long ms) {
        prefs.edit().putLong(KEY_WATCHED_MS, Math.max(0L, ms)).apply();
    }

    long getRemainingMs() {
        return Math.max(0L, getLimitMs() - getWatchedMs());
    }

    void grantMoreTime() {
        grantMoreTime(0);
    }

    void grantMoreTime(int sessionMinutes) {
        SharedPreferences.Editor ed = prefs.edit()
                .putLong(KEY_WATCHED_MS, 0L)
                .putBoolean(KEY_LOCKED, false);
        if (sessionMinutes > 0) {
            ed.putInt(KEY_SESSION_LIMIT_MIN, sessionMinutes);
        } else {
            ed.putInt(KEY_SESSION_LIMIT_MIN, 0);
        }
        ed.apply();
    }

    void lockFromTimeout() {
        prefs.edit()
                .putBoolean(KEY_LOCKED, true)
                .putInt(KEY_SESSION_LIMIT_MIN, 0)
                .apply();
    }

    String getOrCreateDeviceId() {
        String id = prefs.getString(KEY_DEVICE_ID, null);
        if (id == null || id.isEmpty()) {
            id = "tv_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            prefs.edit().putString(KEY_DEVICE_ID, id).apply();
        }
        return id;
    }

    String getDeviceName() {
        String stored = prefs.getString(KEY_DEVICE_NAME, null);
        if (stored != null && !stored.trim().isEmpty()) {
            return stored.trim();
        }
        String model = Build.MODEL == null ? "Android TV" : Build.MODEL.trim();
        return model.isEmpty() ? "Android TV" : model;
    }

    String getRemoteUrl() {
        return prefs.getString(KEY_REMOTE_URL, "");
    }

    String getDeviceToken() {
        return prefs.getString(KEY_DEVICE_TOKEN, "");
    }

    boolean isRemotePaired() {
        String url = getRemoteUrl();
        String token = getDeviceToken();
        return url != null && !url.isEmpty() && token != null && !token.isEmpty();
    }

    void setRemoteConfig(String url, String token) {
        prefs.edit()
                .putString(KEY_REMOTE_URL, url == null ? "" : url.trim())
                .putString(KEY_DEVICE_TOKEN, token == null ? "" : token.trim())
                .remove(KEY_LAST_SYNC_ERROR)
                .apply();
    }

    void clearRemoteConfig() {
        prefs.edit()
                .remove(KEY_REMOTE_URL)
                .remove(KEY_DEVICE_TOKEN)
                .remove(KEY_LAST_SYNC_MS)
                .remove(KEY_LAST_SYNC_ERROR)
                .apply();
    }

    long getLastSyncMs() {
        return prefs.getLong(KEY_LAST_SYNC_MS, 0L);
    }

    String getLastSyncError() {
        return prefs.getString(KEY_LAST_SYNC_ERROR, null);
    }

    void recordSyncSuccess() {
        prefs.edit()
                .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                .remove(KEY_LAST_SYNC_ERROR)
                .apply();
    }

    void recordSyncError(String message) {
        prefs.edit()
                .putString(KEY_LAST_SYNC_ERROR, message == null ? "Sync failed" : message)
                .apply();
    }

    Set<String> getWatchedPackages() {
        Set<String> stored = prefs.getStringSet(KEY_WATCHED_PACKAGES, null);
        if (stored == null) {
            return new HashSet<>(DEFAULT_PACKAGES);
        }
        return new HashSet<>(stored);
    }

    void setWatchedPackages(Set<String> packages) {
        prefs.edit().putStringSet(KEY_WATCHED_PACKAGES, new HashSet<>(packages)).apply();
    }

    @SuppressWarnings("deprecation")
    static boolean hasUsageAccess(Context context) {
        AppOpsManager appOps = context.getSystemService(AppOpsManager.class);
        if (appOps == null) return false;
        int mode = Build.VERSION.SDK_INT >= 29
                ? appOps.unsafeCheckOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(),
                        context.getPackageName())
                : appOps.checkOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(),
                        context.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    static boolean hasOverlayPermission(Context context) {
        return Settings.canDrawOverlays(context);
    }

    static String formatDuration(long ms) {
        long totalSec = Math.max(0L, (ms + 999L) / 1000L);
        long mins = totalSec / 60L;
        long secs = totalSec % 60L;
        return String.format(Locale.US, "%d:%02d", mins, secs);
    }

    private static String hashPin(String salt, String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((salt + ":" + pin).getBytes(StandardCharsets.UTF_8));
            return toHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
