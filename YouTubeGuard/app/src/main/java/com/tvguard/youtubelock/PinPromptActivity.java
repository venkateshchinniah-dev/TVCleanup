package com.tvguard.youtubelock;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Floating PIN prompt shown over YouTube after the watch limit (or when reopening YouTube while
 * locked). Supports Stealth D-pad arrow PINs, 4-digit numeric PINs, and remote approval from the
 * TrueNAS YouTube Guard WebApp.
 */
public class PinPromptActivity extends Activity {
    static final String EXTRA_ALREADY_LOCKED = "already_locked";
    private static final int MAX_WRONG_ATTEMPTS = 5;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private GuardStore store;
    private UiHelper.PinPad numericPad;
    private UiHelper.DpadPinPad dpadPad;
    private TextView remoteStatusView;
    private TextView countdownView;
    private boolean renderedDpad;
    private boolean renderedStealth;
    private int secondsLeft;
    private int wrongAttempts;
    private boolean unlocked;
    private boolean closed;
    private boolean receiverRegistered;

    private final BroadcastReceiver remoteReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (unlocked || closed) return;
            String action = intent == null ? null : intent.getStringExtra(WatchdogService.EXTRA_REMOTE_ACTION);
            if ("approve".equals(action) || !store.isLocked()) {
                unlocked = true;
                handler.removeCallbacks(countdownTick);
                finish();
                return;
            }
            if ("deny".equals(action)) {
                closeTargetApp();
                return;
            }
            updateRemoteStatusLabel();
        }
    };

    private final Runnable countdownTick = new Runnable() {
        @Override
        public void run() {
            if (unlocked || closed) return;
            if (!store.isLocked()) {
                unlocked = true;
                finish();
                return;
            }
            updateRemoteStatusLabel();
            if (secondsLeft <= 0) {
                closeTargetApp();
                return;
            }
            countdownView.setText("Closing YouTube automatically in " + secondsLeft + "s");
            secondsLeft--;
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new GuardStore(this);
        buildUi();
        updateLabels(getIntent());
    }

    private void buildUi() {
        renderedDpad = store.isDpadPin();
        renderedStealth = store.isStealthKeypad();
        numericPad = null;
        dpadPad = null;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(UiHelper.roundBox(this, UiHelper.COLOR_CARD, 18, 1, 0x33FFFFFF));
        int pad = UiHelper.dp(this, 22);
        card.setPadding(pad, pad, pad, pad);

        if (renderedDpad) {
            dpadPad = new UiHelper.DpadPinPad(this, false, this::onPinSubmitted);
            card.addView(dpadPad.root);
        } else {
            numericPad = new UiHelper.PinPad(this, renderedStealth, this::onPinSubmitted);
            card.addView(numericPad.root);
        }

        remoteStatusView = UiHelper.label(this, 13, 0xFF64B5F6, true);
        remoteStatusView.setGravity(Gravity.CENTER);
        remoteStatusView.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 2));
        card.addView(remoteStatusView);

        countdownView = UiHelper.label(this, 13, UiHelper.COLOR_WARN, true);
        countdownView.setGravity(Gravity.CENTER);
        countdownView.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 8));
        card.addView(countdownView);

        TextView closeBtn = UiHelper.tvButton(
                this, "Close YouTube", UiHelper.COLOR_BTN_SECONDARY, UiHelper.COLOR_BTN_FOCUS, 224, 42);
        closeBtn.setOnClickListener(v -> closeTargetApp());
        card.addView(closeBtn);

        FrameLayout root = new FrameLayout(this);
        root.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        setContentView(root);

        if (renderedDpad) {
            closeBtn.requestFocus();
        } else if (numericPad.firstKey != null) {
            numericPad.firstKey.requestFocus();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        unlocked = false;
        closed = false;
        wrongAttempts = 0;
        if (renderedDpad != store.isDpadPin() || renderedStealth != store.isStealthKeypad()) {
            buildUi();
        }
        updateLabels(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!store.isLocked()) {
            unlocked = true;
            finish();
            return;
        }
        registerRemoteReceiver();
        WatchdogService.setPromptVisible(this, true);
        updateRemoteStatusLabel();
        secondsLeft = store.getPromptTimeoutSec();
        handler.removeCallbacks(countdownTick);
        handler.post(countdownTick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(countdownTick);
        unregisterRemoteReceiver();
        WatchdogService.setPromptVisible(this, false);
        super.onPause();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!unlocked && !closed) {
            closed = true;
            UiHelper.closeWatchedApps(this);
            finish();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (dpadPad != null && dpadPad.handleKeyEvent(event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            closeTargetApp();
            return true;
        }
        if (numericPad != null && numericPad.onHardwareKey(keyCode)) {
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerRemoteReceiver() {
        if (receiverRegistered) return;
        IntentFilter filter = new IntentFilter(WatchdogService.ACTION_REMOTE_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(remoteReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(remoteReceiver, filter);
        }
        receiverRegistered = true;
    }

    private void unregisterRemoteReceiver() {
        if (!receiverRegistered) return;
        try {
            unregisterReceiver(remoteReceiver);
        } catch (IllegalArgumentException ignored) {
            // Already unregistered
        }
        receiverRegistered = false;
    }

    private void updateRemoteStatusLabel() {
        if (remoteStatusView == null) return;
        if (!store.isRemotePaired()) {
            remoteStatusView.setVisibility(View.GONE);
            return;
        }
        remoteStatusView.setVisibility(View.VISIBLE);
        String err = store.getLastSyncError();
        if (err == null || err.isEmpty()) {
            remoteStatusView.setText("Waiting for TrueNAS WebApp approval...");
            remoteStatusView.setTextColor(0xFF64B5F6);
        } else {
            remoteStatusView.setText("WebApp offline (" + err + ") — enter PIN");
            remoteStatusView.setTextColor(UiHelper.COLOR_TEXT_MUTED);
        }
    }

    private void updateLabels(Intent intent) {
        int mins = store.getLimitMinutes();
        boolean alreadyLocked = intent != null && intent.getBooleanExtra(EXTRA_ALREADY_LOCKED, false);
        String title = alreadyLocked ? "YouTube is Locked" : (mins + " Minutes Reached");
        if (dpadPad != null) {
            String sub = store.isRemotePaired()
                    ? "Approve in WebApp or press 4-arrow PIN (OK = Close)"
                    : "Press 4-direction D-pad PIN (OK = Close)";
            dpadPad.resetPrompt(title, sub, false);
        } else if (numericPad != null) {
            String sub = renderedStealth
                    ? "Enter PIN (highlight hidden, starts on 1)"
                    : (alreadyLocked ? "Enter parent PIN for " + mins + " minutes" : "Enter parent PIN to continue watching");
            numericPad.resetPrompt(title, sub);
            if (numericPad.firstKey != null) {
                numericPad.firstKey.requestFocus();
            }
        }
        updateRemoteStatusLabel();
        secondsLeft = store.getPromptTimeoutSec();
    }

    private void onPinSubmitted(String pin) {
        if (store.verifyPin(pin)) {
            unlocked = true;
            wrongAttempts = 0;
            handler.removeCallbacks(countdownTick);
            store.grantMoreTime();
            WatchdogService.syncNow(this);
            finish();
        } else {
            wrongAttempts++;
            if (wrongAttempts >= MAX_WRONG_ATTEMPTS) {
                Toast.makeText(this, "Too many wrong attempts — closing YouTube", Toast.LENGTH_SHORT).show();
                closeTargetApp();
                return;
            }
            String err = "Incorrect PIN (" + wrongAttempts + "/" + MAX_WRONG_ATTEMPTS + ")";
            if (dpadPad != null) dpadPad.showError(err);
            if (numericPad != null) {
                numericPad.showError(err);
                if (renderedStealth && numericPad.firstKey != null) {
                    numericPad.firstKey.requestFocus();
                }
            }
        }
    }

    private void closeTargetApp() {
        if (closed || unlocked) return;
        closed = true;
        handler.removeCallbacks(countdownTick);
        store.setLocked(true);
        WatchdogService.syncNow(this);
        UiHelper.closeWatchedApps(this);
        finish();
    }
}
