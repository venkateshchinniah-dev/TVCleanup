package com.tvguard.youtubelock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground watchdog service that monitors active foreground apps using UsageStatsManager,
 * counts active watch time for watched apps (YouTube / SmartTube), launches PinPromptActivity
 * whenever the configured limit (default 30 min) is reached or the app is reopened while locked,
 * and syncs approval state with the TrueNAS YouTube Guard WebApp when paired.
 */
public class WatchdogService extends Service {
    private static final String TAG = "YouTubeGuard.Watchdog";
    private static final String CHANNEL_ID = "youtube_guard_monitor";
    private static final int NOTIF_ID = 101;
    private static final long POLL_INTERVAL_MS = 1000L;
    private static final long INITIAL_LOOKBACK_MS = 12L * 60L * 60L * 1000L;
    private static final long PROMPT_COOLDOWN_MS = 1500L;

    private static final long SYNC_INTERVAL_PROMPT_MS = 1500L;
    private static final long SYNC_INTERVAL_LOCKED_MS = 3000L;
    private static final long SYNC_INTERVAL_WATCHING_MS = 5000L;
    private static final long SYNC_INTERVAL_IDLE_MS = 15000L;

    static final String ACTION_REFRESH = "com.tvguard.youtubelock.ACTION_REFRESH";
    static final String ACTION_SYNC_NOW = "com.tvguard.youtubelock.ACTION_SYNC_NOW";
    static final String ACTION_PROMPT_SHOWN = "com.tvguard.youtubelock.ACTION_PROMPT_SHOWN";
    static final String ACTION_PROMPT_HIDDEN = "com.tvguard.youtubelock.ACTION_PROMPT_HIDDEN";
    static final String ACTION_REMOTE_STATE_CHANGED = "com.tvguard.youtubelock.REMOTE_STATE_CHANGED";
    static final String EXTRA_REMOTE_ACTION = "remote_action";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService syncExecutor = Executors.newSingleThreadExecutor();
    private final Set<String> pendingAckIds = new LinkedHashSet<>();
    private final Set<String> appliedCmdIds = new LinkedHashSet<>();

    private GuardStore store;
    private UsageStatsManager usageStats;
    private PowerManager powerManager;

    private String foregroundPkg;
    private String foregroundClass;
    private long lastEventQueryMs;
    private long lastTickElapsedMs;
    private long lastPromptLaunchMs;
    private long lastSyncAttemptElapsedMs;
    private boolean syncInFlight;
    private boolean promptVisible;
    private String lastNotifText;

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            tick();
            handler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            lastTickElapsedMs = SystemClock.elapsedRealtime();
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                tick();
            }
        }
    };

    static void startIfReady(Context context) {
        GuardStore s = new GuardStore(context);
        if (!s.hasPin() || (!s.isEnabled() && !s.isRemotePaired())) return;
        sendServiceAction(context, null);
    }

    static void refresh(Context context) {
        sendServiceAction(context, ACTION_REFRESH);
    }

    static void syncNow(Context context) {
        sendServiceAction(context, ACTION_SYNC_NOW);
    }

    static void setPromptVisible(Context context, boolean visible) {
        sendServiceAction(context, visible ? ACTION_PROMPT_SHOWN : ACTION_PROMPT_HIDDEN);
    }

    private static void sendServiceAction(Context context, String action) {
        Intent i = new Intent(context, WatchdogService.class);
        if (action != null) i.setAction(action);
        try {
            context.startForegroundService(i);
        } catch (RuntimeException e) {
            Log.w(TAG, "Service call skipped (" + action + "): " + e.getMessage());
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        store = new GuardStore(this);
        usageStats = getSystemService(UsageStatsManager.class);
        powerManager = getSystemService(PowerManager.class);

        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_MIN);
            nm.createNotificationChannel(ch);
        }

        Notification notif = buildNotification(getString(R.string.notif_idle, store.getEffectiveLimitMinutes()));
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        long nowWall = System.currentTimeMillis();
        lastEventQueryMs = Math.max(0L, nowWall - INITIAL_LOOKBACK_MS);
        lastTickElapsedMs = SystemClock.elapsedRealtime();

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screenReceiver, filter);

        handler.post(pollTask);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!store.hasPin() || (!store.isEnabled() && !store.isRemotePaired())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent == null ? null : intent.getAction();
        boolean forceSync = false;
        if (ACTION_PROMPT_SHOWN.equals(action)) {
            promptVisible = true;
            forceSync = true;
        } else if (ACTION_PROMPT_HIDDEN.equals(action)) {
            promptVisible = false;
            forceSync = true;
        } else if (ACTION_SYNC_NOW.equals(action) || ACTION_REFRESH.equals(action)) {
            forceSync = true;
        }
        tick();
        if (forceSync) {
            maybeTriggerSync(true, isWatchingTarget());
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(pollTask);
        unregisterReceiver(screenReceiver);
        syncExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void tick() {
        if (!store.hasPin() || (!store.isEnabled() && !store.isRemotePaired())) {
            stopSelf();
            return;
        }
        long nowElapsed = SystemClock.elapsedRealtime();
        long deltaMs = Math.min(3000L, Math.max(0L, nowElapsed - lastTickElapsedMs));
        lastTickElapsedMs = nowElapsed;

        if (!store.isEnabled()) {
            updateNotification(getString(R.string.notif_paused));
            maybeTriggerSync(false, false);
            return;
        }

        if (!GuardStore.hasUsageAccess(this)) {
            updateNotification(getString(R.string.notif_idle, store.getEffectiveLimitMinutes()));
            maybeTriggerSync(false, false);
            return;
        }

        pollForegroundApp();

        boolean interactive = powerManager == null || powerManager.isInteractive();
        if (!interactive) {
            maybeTriggerSync(false, false);
            return;
        }

        boolean watchingTarget = isWatchingTarget();

        if (store.isLocked()) {
            updateNotification(getString(R.string.notif_locked));
            if (watchingTarget) {
                launchPinPrompt(true);
            }
            maybeTriggerSync(false, watchingTarget);
            return;
        }

        if (watchingTarget && deltaMs > 0L) {
            long updatedWatched = store.getWatchedMs() + deltaMs;
            store.setWatchedMs(updatedWatched);
            if (updatedWatched >= store.getLimitMs()) {
                store.lockFromTimeout();
                updateNotification(getString(R.string.notif_locked));
                launchPinPrompt(false);
                maybeTriggerSync(true, true);
                return;
            }
            String rem = GuardStore.formatDuration(store.getRemainingMs());
            updateNotification(getString(R.string.notif_watching, rem));
        } else {
            updateNotification(getString(R.string.notif_idle, store.getEffectiveLimitMinutes()));
        }

        maybeTriggerSync(false, watchingTarget);
    }

    private boolean isWatchingTarget() {
        Set<String> watched = store.getWatchedPackages();
        return foregroundPkg != null && watched.contains(foregroundPkg);
    }

    private void maybeTriggerSync(boolean force, boolean watchingTarget) {
        if (!store.isRemotePaired() || syncInFlight) return;
        long nowElapsed = SystemClock.elapsedRealtime();
        long interval;
        if (promptVisible) {
            interval = SYNC_INTERVAL_PROMPT_MS;
        } else if (store.isLocked()) {
            interval = SYNC_INTERVAL_LOCKED_MS;
        } else if (watchingTarget) {
            interval = SYNC_INTERVAL_WATCHING_MS;
        } else {
            interval = SYNC_INTERVAL_IDLE_MS;
        }
        if (!force && (nowElapsed - lastSyncAttemptElapsedMs) < interval) {
            return;
        }

        lastSyncAttemptElapsedMs = nowElapsed;
        syncInFlight = true;

        final String baseUrl = store.getRemoteUrl();
        final String token = store.getDeviceToken();
        final List<String> ackSnapshot = new ArrayList<>(pendingAckIds);
        final JSONObject payload = new JSONObject();
        try {
            payload.put("device_id", store.getOrCreateDeviceId());
            payload.put("device_name", store.getDeviceName());
            payload.put("enabled", store.isEnabled());
            payload.put("locked", store.isLocked());
            payload.put("prompt_visible", promptVisible);
            payload.put("watched_ms", store.getWatchedMs());
            payload.put("limit_minutes", store.getEffectiveLimitMinutes());
            payload.put("default_limit_minutes", store.getLimitMinutes());
            payload.put("remaining_ms", store.getRemainingMs());
            payload.put("foreground_pkg", foregroundPkg == null ? "" : foregroundPkg);
            if (!ackSnapshot.isEmpty()) {
                payload.put("ack_ids", new JSONArray(ackSnapshot));
            }
        } catch (JSONException e) {
            syncInFlight = false;
            return;
        }

        syncExecutor.execute(() -> {
            RemoteClient.SyncResult res = RemoteClient.syncState(baseUrl, token, payload);
            handler.post(() -> handleSyncResult(res, ackSnapshot));
        });
    }

    private void handleSyncResult(RemoteClient.SyncResult res, List<String> acked) {
        syncInFlight = false;
        if (res.unauthorized) {
            store.clearRemoteConfig();
            pendingAckIds.clear();
            sendRemoteBroadcast("unpair");
            Toast.makeText(this, "YouTube Guard unpaired by WebApp", Toast.LENGTH_LONG).show();
            return;
        }
        if (!res.ok) {
            store.recordSyncError(res.error);
            sendRemoteBroadcast("sync_error");
            return;
        }

        store.recordSyncSuccess();
        pendingAckIds.removeAll(acked);

        boolean stateChanged = false;
        for (RemoteClient.RemoteCommand cmd : res.commands) {
            if (cmd.id == null || cmd.id.isEmpty()) continue;
            pendingAckIds.add(cmd.id);
            if (appliedCmdIds.contains(cmd.id)) {
                continue;
            }
            rememberAppliedCmd(cmd.id);
            stateChanged |= applyRemoteCommand(cmd);
        }

        if (stateChanged) {
            tick();
            if (!pendingAckIds.isEmpty()) {
                maybeTriggerSync(true, isWatchingTarget());
            }
        } else {
            sendRemoteBroadcast("sync_ok");
        }
    }

    private void rememberAppliedCmd(String id) {
        appliedCmdIds.add(id);
        while (appliedCmdIds.size() > 40) {
            Iterator<String> it = appliedCmdIds.iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
    }

    private boolean applyRemoteCommand(RemoteClient.RemoteCommand cmd) {
        switch (cmd.action) {
            case "approve": {
                int mins = cmd.minutes > 0 ? cmd.minutes : store.getLimitMinutes();
                store.grantMoreTime(mins);
                Toast.makeText(
                        this,
                        "YouTube unlocked via WebApp (+" + mins + " min)",
                        Toast.LENGTH_LONG).show();
                sendRemoteBroadcast("approve");
                return true;
            }
            case "deny": {
                store.setLocked(true);
                sendRemoteBroadcast("deny");
                if (!promptVisible) {
                    UiHelper.closeWatchedApps(this);
                }
                return true;
            }
            case "lock_now": {
                store.setLocked(true);
                sendRemoteBroadcast("lock_now");
                if (isWatchingTarget()) {
                    launchPinPrompt(true);
                }
                return true;
            }
            case "set_limit": {
                if (cmd.minutes >= 1) {
                    store.setLimitMinutes(cmd.minutes);
                }
                sendRemoteBroadcast("set_limit");
                return true;
            }
            case "set_enabled": {
                store.setEnabled(cmd.enabled);
                sendRemoteBroadcast("set_enabled");
                return true;
            }
            case "unpair": {
                store.clearRemoteConfig();
                pendingAckIds.clear();
                sendRemoteBroadcast("unpair");
                return true;
            }
            default:
                return false;
        }
    }

    private void sendRemoteBroadcast(String remoteAction) {
        Intent i = new Intent(ACTION_REMOTE_STATE_CHANGED);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_REMOTE_ACTION, remoteAction);
        sendBroadcast(i);
    }

    private void pollForegroundApp() {
        if (usageStats == null) return;
        long nowWall = System.currentTimeMillis();
        long from = Math.min(lastEventQueryMs, nowWall);
        UsageEvents events = usageStats.queryEvents(from, nowWall);
        if (events == null) return;

        UsageEvents.Event ev = new UsageEvents.Event();
        long newestTs = lastEventQueryMs;
        while (events.hasNextEvent()) {
            events.getNextEvent(ev);
            if (ev.getTimeStamp() > newestTs) {
                newestTs = ev.getTimeStamp();
            }
            int type = ev.getEventType();
            if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                foregroundPkg = ev.getPackageName();
                foregroundClass = ev.getClassName();
            } else if (type == UsageEvents.Event.ACTIVITY_PAUSED
                    || type == UsageEvents.Event.ACTIVITY_STOPPED) {
                if (ev.getPackageName() != null
                        && ev.getPackageName().equals(foregroundPkg)
                        && (foregroundClass == null || foregroundClass.equals(ev.getClassName()))) {
                    foregroundPkg = null;
                    foregroundClass = null;
                }
            }
        }
        if (newestTs >= lastEventQueryMs) {
            lastEventQueryMs = newestTs + 1L;
        }
    }

    private void launchPinPrompt(boolean alreadyLocked) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastPromptLaunchMs < PROMPT_COOLDOWN_MS) {
            return;
        }
        lastPromptLaunchMs = now;
        Intent i = new Intent(this, PinPromptActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(PinPromptActivity.EXTRA_ALREADY_LOCKED, alreadyLocked);
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            Log.e(TAG, "Failed to launch PinPromptActivity: " + e.getMessage());
        }
    }

    private void updateNotification(String text) {
        if (text.equals(lastNotifText)) return;
        lastNotifText = text;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification(text));
        }
    }

    private Notification buildNotification(String text) {
        PendingIntent pi = PendingIntent.getActivity(
                this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_foreground)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
