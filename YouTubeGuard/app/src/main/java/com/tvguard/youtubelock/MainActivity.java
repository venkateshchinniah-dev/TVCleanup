package com.tvguard.youtubelock;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Parent setup & settings screen for YouTube Guard.
 * Protected by the parent PIN once created, and relocks whenever the user leaves the app.
 */
public class MainActivity extends Activity {
    private static final int[] LIMIT_OPTIONS = {5, 15, 30, 45, 60};
    private static final int[] TIMEOUT_OPTIONS = {30, 45, 60};
    private static final List<String> PRIORITY_PACKAGES = Arrays.asList(
            "com.google.android.youtube.tv",
            "org.smarttube.stable",
            "com.google.android.youtube.tvmusic"
    );

    private enum PinStage {
        CHOOSE_TYPE,
        CREATE_DPAD_FIRST,
        CREATE_DPAD_CONFIRM,
        CREATE_NUM_FIRST,
        CREATE_NUM_CONFIRM,
        VERIFY_OPEN
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private GuardStore store;
    private boolean sessionUnlocked;
    private boolean changingExistingPin;
    private boolean inWebAppSetup;
    private boolean pairingActive;
    private PinStage pinStage;
    private String pendingPin;
    private UiHelper.PinPad activeNumericPad;
    private UiHelper.DpadPinPad activeDpadPad;

    private TextView statusTitle;
    private TextView statusDetail;
    private TextView permStatus;
    private TextView remoteStatus;

    private final Runnable statusRefresh = new Runnable() {
        @Override
        public void run() {
            if (sessionUnlocked) {
                updateDashboardLabels();
                handler.postDelayed(this, 1000L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new GuardStore(this);
        renderCurrentScreen();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (store.hasPin()) {
            WatchdogService.startIfReady(this);
        }
        if (sessionUnlocked) {
            updateDashboardLabels();
            handler.removeCallbacks(statusRefresh);
            handler.post(statusRefresh);
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(statusRefresh);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        pairingActive = false;
        handler.removeCallbacksAndMessages(null);
        bgExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (sessionUnlocked) {
            sessionUnlocked = false;
            changingExistingPin = false;
            inWebAppSetup = false;
            pairingActive = false;
            renderCurrentScreen();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (activeDpadPad != null && activeDpadPad.handleKeyEvent(event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && (changingExistingPin || inWebAppSetup)) {
            changingExistingPin = false;
            inWebAppSetup = false;
            pairingActive = false;
            showDashboard();
            return true;
        }
        if (activeNumericPad != null && activeNumericPad.onHardwareKey(keyCode)) {
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void renderCurrentScreen() {
        handler.removeCallbacks(statusRefresh);
        if (!store.hasPin()) {
            sessionUnlocked = false;
            changingExistingPin = false;
            showPinTypeChooser();
        } else if (!sessionUnlocked) {
            showPinGate(PinStage.VERIFY_OPEN);
        } else {
            showDashboard();
        }
    }

    private void showPinTypeChooser() {
        pinStage = PinStage.CHOOSE_TYPE;
        activeNumericPad = null;
        activeDpadPad = null;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(UiHelper.roundBox(this, UiHelper.COLOR_CARD, 18, 1, 0x33FFFFFF));
        int pad = UiHelper.dp(this, 26);
        card.setPadding(pad, pad, pad, pad);

        TextView title = UiHelper.label(this, 22, Color.WHITE, true);
        title.setText(changingExistingPin ? "Change Parent PIN" : "YouTube Guard Setup");
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        TextView sub = UiHelper.label(this, 14, UiHelper.COLOR_TEXT_MUTED, false);
        sub.setText("Choose how you want to enter your PIN on TV:");
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 16));
        card.addView(sub);

        TextView dpadBtn = UiHelper.tvButton(
                this,
                "D-Pad Arrow PIN (Hidden — Recommended)",
                UiHelper.COLOR_OK,
                UiHelper.COLOR_BTN_FOCUS,
                380, 48);
        dpadBtn.setOnClickListener(v -> showPinGate(PinStage.CREATE_DPAD_FIRST));
        card.addView(dpadBtn);

        TextView dpadHint = UiHelper.label(this, 12, UiHelper.COLOR_TEXT_MUTED, false);
        dpadHint.setText("Press 4 remote arrows (Up/Down/Left/Right). Nothing highlights on screen.");
        dpadHint.setGravity(Gravity.CENTER);
        dpadHint.setPadding(0, UiHelper.dp(this, 4), 0, UiHelper.dp(this, 14));
        card.addView(dpadHint);

        TextView numBtn = UiHelper.tvButton(
                this,
                "4-Digit Number PIN (0–9 Keypad)",
                UiHelper.COLOR_BTN,
                UiHelper.COLOR_BTN_FOCUS,
                380, 46);
        numBtn.setOnClickListener(v -> showPinGate(PinStage.CREATE_NUM_FIRST));
        card.addView(numBtn);

        if (changingExistingPin) {
            TextView cancelBtn = UiHelper.tvButton(
                    this, "Cancel", UiHelper.COLOR_BTN_SECONDARY, UiHelper.COLOR_BTN_FOCUS, 220, 42);
            LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) cancelBtn.getLayoutParams();
            clp.topMargin = UiHelper.dp(this, 14);
            cancelBtn.setOnClickListener(v -> {
                changingExistingPin = false;
                showDashboard();
            });
            card.addView(cancelBtn);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(UiHelper.COLOR_BG);
        root.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        setContentView(root);
        dpadBtn.requestFocus();
    }

    private void showPinGate(PinStage stage) {
        pinStage = stage;
        pendingPin = null;
        activeNumericPad = null;
        activeDpadPad = null;

        boolean useDpad = stage == PinStage.CREATE_DPAD_FIRST
                || stage == PinStage.CREATE_DPAD_CONFIRM
                || (stage == PinStage.VERIFY_OPEN && store.isDpadPin());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(UiHelper.roundBox(this, UiHelper.COLOR_CARD, 18, 1, 0x33FFFFFF));
        int pad = UiHelper.dp(this, 22);
        card.setPadding(pad, pad, pad, pad);

        TextView actionBtn = null;
        if (useDpad) {
            boolean showArrows = stage != PinStage.VERIFY_OPEN;
            activeDpadPad = new UiHelper.DpadPinPad(this, showArrows, this::handlePinGateInput);
            card.addView(activeDpadPad.root);
            if (stage == PinStage.CREATE_DPAD_FIRST) {
                activeDpadPad.resetPrompt("Create D-Pad PIN", "Press any 4 arrows (Up / Down / Left / Right)", true);
            } else {
                activeDpadPad.resetPrompt("YouTube Guard", "Press your 4-direction D-pad PIN (OK = Exit)", false);
            }

            String actionLabel = stage == PinStage.VERIFY_OPEN ? "Exit" : "Cancel";
            actionBtn = UiHelper.tvButton(
                    this, actionLabel, UiHelper.COLOR_BTN_SECONDARY, UiHelper.COLOR_BTN_FOCUS, 220, 42);
            LinearLayout.LayoutParams alp = (LinearLayout.LayoutParams) actionBtn.getLayoutParams();
            alp.topMargin = UiHelper.dp(this, 8);
            actionBtn.setOnClickListener(v -> {
                if (stage == PinStage.VERIFY_OPEN) {
                    finish();
                } else if (changingExistingPin) {
                    changingExistingPin = false;
                    showDashboard();
                } else {
                    showPinTypeChooser();
                }
            });
            card.addView(actionBtn);
        } else {
            boolean stealth = stage == PinStage.VERIFY_OPEN && store.isStealthKeypad();
            activeNumericPad = new UiHelper.PinPad(this, stealth, this::handlePinGateInput);
            card.addView(activeNumericPad.root);
            if (stage == PinStage.CREATE_NUM_FIRST) {
                activeNumericPad.resetPrompt("Create 4-Digit PIN", "Enter a 4-digit parent PIN");
            } else {
                String sub = stealth
                        ? "Enter PIN (highlight hidden, starts on 1)"
                        : "Enter parent PIN to open settings";
                activeNumericPad.resetPrompt("YouTube Guard", sub);
            }
            if (stage == PinStage.CREATE_NUM_FIRST) {
                TextView cancel = UiHelper.tvButton(
                        this, "Back", UiHelper.COLOR_BTN_SECONDARY, UiHelper.COLOR_BTN_FOCUS, 220, 42);
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) cancel.getLayoutParams();
                lp.topMargin = UiHelper.dp(this, 8);
                cancel.setOnClickListener(v -> showPinTypeChooser());
                card.addView(cancel);
            }
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(UiHelper.COLOR_BG);
        root.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        setContentView(root);

        if (actionBtn != null) {
            actionBtn.requestFocus();
        } else if (activeNumericPad != null && activeNumericPad.firstKey != null) {
            activeNumericPad.firstKey.requestFocus();
        }
    }

    private void handlePinGateInput(String pin) {
        switch (pinStage) {
            case CREATE_DPAD_FIRST:
                pendingPin = pin;
                pinStage = PinStage.CREATE_DPAD_CONFIRM;
                activeDpadPad.resetPrompt("Confirm D-Pad PIN", "Press the same 4 arrows again", true);
                break;
            case CREATE_DPAD_CONFIRM:
                if (pin.equals(pendingPin)) {
                    store.setPin(pin, GuardStore.PIN_TYPE_DPAD);
                    sessionUnlocked = true;
                    changingExistingPin = false;
                    WatchdogService.startIfReady(this);
                    Toast.makeText(this, "Stealth D-Pad PIN saved", Toast.LENGTH_SHORT).show();
                    showDashboard();
                } else {
                    pendingPin = null;
                    pinStage = PinStage.CREATE_DPAD_FIRST;
                    activeDpadPad.resetPrompt("Arrows Did Not Match", "Press any 4 arrows again", true);
                    activeDpadPad.showError("Try again");
                }
                break;
            case CREATE_NUM_FIRST:
                pendingPin = pin;
                pinStage = PinStage.CREATE_NUM_CONFIRM;
                activeNumericPad.resetPrompt("Confirm 4-Digit PIN", "Enter the same 4-digit PIN again");
                if (activeNumericPad.firstKey != null) activeNumericPad.firstKey.requestFocus();
                break;
            case CREATE_NUM_CONFIRM:
                if (pin.equals(pendingPin)) {
                    store.setPin(pin, GuardStore.PIN_TYPE_NUMERIC);
                    sessionUnlocked = true;
                    changingExistingPin = false;
                    WatchdogService.startIfReady(this);
                    Toast.makeText(this, "Parent PIN saved", Toast.LENGTH_SHORT).show();
                    showDashboard();
                } else {
                    pendingPin = null;
                    pinStage = PinStage.CREATE_NUM_FIRST;
                    activeNumericPad.resetPrompt("PINs Did Not Match", "Enter a 4-digit parent PIN");
                    activeNumericPad.showError("Try again");
                    if (activeNumericPad.firstKey != null) activeNumericPad.firstKey.requestFocus();
                }
                break;
            case VERIFY_OPEN:
                if (store.verifyPin(pin)) {
                    sessionUnlocked = true;
                    showDashboard();
                } else {
                    if (activeDpadPad != null) activeDpadPad.showError("Incorrect PIN");
                    if (activeNumericPad != null) {
                        activeNumericPad.showError("Incorrect PIN");
                        if (store.isStealthKeypad() && activeNumericPad.firstKey != null) {
                            activeNumericPad.firstKey.requestFocus();
                        }
                    }
                }
                break;
            case CHOOSE_TYPE:
                break;
        }
    }

    private void showDashboard() {
        inWebAppSetup = false;
        pairingActive = false;
        activeNumericPad = null;
        activeDpadPad = null;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiHelper.COLOR_BG);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = UiHelper.dp(this, 32);
        container.setPadding(pad, UiHelper.dp(this, 24), pad, UiHelper.dp(this, 32));

        TextView header = UiHelper.label(this, 26, Color.WHITE, true);
        header.setText("YouTube Guard");
        container.addView(header);

        // Status card
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setBackground(UiHelper.roundBox(this, UiHelper.COLOR_CARD, 14, 1, 0x33FFFFFF));
        int cardPad = UiHelper.dp(this, 18);
        statusCard.setPadding(cardPad, cardPad, cardPad, cardPad);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = UiHelper.dp(this, 12);
        statusLp.bottomMargin = UiHelper.dp(this, 16);

        statusTitle = UiHelper.label(this, 18, Color.WHITE, true);
        statusDetail = UiHelper.label(this, 14, UiHelper.COLOR_TEXT_MUTED, false);
        statusDetail.setPadding(0, UiHelper.dp(this, 4), 0, UiHelper.dp(this, 4));
        permStatus = UiHelper.label(this, 14, UiHelper.COLOR_OK, true);
        remoteStatus = UiHelper.label(this, 14, 0xFF64B5F6, true);
        remoteStatus.setPadding(0, UiHelper.dp(this, 4), 0, 0);
        statusCard.addView(statusTitle);
        statusCard.addView(statusDetail);
        statusCard.addView(permStatus);
        statusCard.addView(remoteStatus);
        container.addView(statusCard, statusLp);

        // Primary actions
        LinearLayout row1 = makeRow(container);
        TextView toggleBtn = addRowButton(row1,
                store.isEnabled() ? "Protection: ON" : "Protection: OFF",
                store.isEnabled() ? UiHelper.COLOR_OK : UiHelper.COLOR_BTN_SECONDARY);
        toggleBtn.setOnClickListener(v -> {
            boolean next = !store.isEnabled();
            store.setEnabled(next);
            if (next) WatchdogService.startIfReady(this);
            else WatchdogService.refresh(this);
            toggleBtn.setText(next ? "Protection: ON" : "Protection: OFF");
            toggleBtn.setBackground(UiHelper.buttonBg(
                    this, next ? UiHelper.COLOR_OK : UiHelper.COLOR_BTN_SECONDARY, UiHelper.COLOR_BTN_FOCUS, 10));
            updateDashboardLabels();
        });

        TextView limitBtn = addRowButton(row1,
                "Limit: " + store.getLimitMinutes() + " min", UiHelper.COLOR_BTN);
        limitBtn.setOnClickListener(v -> {
            int next = cycleOption(LIMIT_OPTIONS, store.getLimitMinutes());
            store.setLimitMinutes(next);
            WatchdogService.refresh(this);
            limitBtn.setText("Limit: " + next + " min");
            updateDashboardLabels();
        });

        TextView timeoutBtn = addRowButton(row1,
                "Auto-Close: " + store.getPromptTimeoutSec() + "s", UiHelper.COLOR_BTN);
        timeoutBtn.setOnClickListener(v -> {
            int next = cycleOption(TIMEOUT_OPTIONS, store.getPromptTimeoutSec());
            store.setPromptTimeoutSec(next);
            timeoutBtn.setText("Auto-Close: " + next + "s");
        });

        LinearLayout row2 = makeRow(container);
        TextView resetBtn = addRowButton(row2, "Reset Timer & Unlock", UiHelper.COLOR_BTN);
        resetBtn.setOnClickListener(v -> {
            store.grantMoreTime();
            WatchdogService.refresh(this);
            updateDashboardLabels();
            Toast.makeText(this, "Timer reset (" + store.getLimitMinutes() + " min available)", Toast.LENGTH_SHORT).show();
        });

        TextView lockNowBtn = addRowButton(row2, "Lock YouTube Now", UiHelper.COLOR_BTN);
        lockNowBtn.setOnClickListener(v -> {
            store.setLocked(true);
            WatchdogService.refresh(this);
            updateDashboardLabels();
            Toast.makeText(this, "YouTube locked", Toast.LENGTH_SHORT).show();
        });

        TextView changePinBtn = addRowButton(row2,
                store.isDpadPin() ? "PIN: D-Pad Arrows" : "Change / Switch PIN",
                UiHelper.COLOR_BTN);
        changePinBtn.setOnClickListener(v -> {
            changingExistingPin = true;
            showPinTypeChooser();
        });

        // Stealth keypad toggle when using 4-digit numeric PIN
        if (!store.isDpadPin()) {
            LinearLayout row3 = makeRow(container);
            TextView stealthBtn = addRowButton(row3,
                    store.isStealthKeypad() ? "Keypad Highlight: Hidden" : "Keypad Highlight: Visible",
                    store.isStealthKeypad() ? UiHelper.COLOR_OK : UiHelper.COLOR_WARN);
            stealthBtn.setOnClickListener(v -> {
                boolean next = !store.isStealthKeypad();
                store.setStealthKeypad(next);
                stealthBtn.setText(next ? "Keypad Highlight: Hidden" : "Keypad Highlight: Visible");
                stealthBtn.setBackground(UiHelper.buttonBg(
                        this, next ? UiHelper.COLOR_OK : UiHelper.COLOR_WARN, UiHelper.COLOR_BTN_FOCUS, 10));
            });

            TextView switchDpadBtn = addRowButton(row3, "Switch to D-Pad Arrow PIN (Best)", UiHelper.COLOR_OK);
            switchDpadBtn.setOnClickListener(v -> {
                changingExistingPin = true;
                showPinGate(PinStage.CREATE_DPAD_FIRST);
            });
        }

        // Remote WebApp Approval (TrueNAS)
        LinearLayout webRow = makeRow(container);
        if (store.isRemotePaired()) {
            TextView webCfgBtn = addRowButton(webRow, "TrueNAS WebApp: Connected", UiHelper.COLOR_OK);
            webCfgBtn.setOnClickListener(v -> showWebAppSetup());

            TextView syncBtn = addRowButton(webRow, "Sync Now", UiHelper.COLOR_BTN);
            syncBtn.setOnClickListener(v -> {
                WatchdogService.syncNow(this);
                Toast.makeText(this, "Syncing with TrueNAS WebApp...", Toast.LENGTH_SHORT).show();
                handler.postDelayed(this::updateDashboardLabels, 1000L);
            });
        } else {
            TextView webCfgBtn = addRowButton(webRow, "Connect TrueNAS WebApp (Remote Approve)", 0xFF1E3A5F);
            webCfgBtn.setOnClickListener(v -> showWebAppSetup());
        }

        // Permission shortcut buttons (shown if either permission is missing)
        if (!GuardStore.hasUsageAccess(this) || !GuardStore.hasOverlayPermission(this)) {
            LinearLayout permRow = makeRow(container);
            if (!GuardStore.hasUsageAccess(this)) {
                TextView usageBtn = addRowButton(permRow, "Grant Usage Access", UiHelper.COLOR_ACCENT);
                usageBtn.setOnClickListener(v -> openSafeSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            }
            if (!GuardStore.hasOverlayPermission(this)) {
                TextView overlayBtn = addRowButton(permRow, "Grant Display Over Apps", UiHelper.COLOR_ACCENT);
                overlayBtn.setOnClickListener(v -> openSafeSettings(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            }
        }

        // Watched apps section
        TextView appsTitle = UiHelper.label(this, 18, Color.WHITE, true);
        appsTitle.setText("Watched Video Apps");
        appsTitle.setPadding(0, UiHelper.dp(this, 14), 0, UiHelper.dp(this, 8));
        container.addView(appsTitle);

        List<AppEntry> entries = loadInstalledVideoApps();
        Set<String> watched = store.getWatchedPackages();
        for (AppEntry entry : entries) {
            boolean checked = watched.contains(entry.pkg);
            TextView appBtn = UiHelper.tvButton(
                    this,
                    formatAppToggle(entry, checked),
                    checked ? 0xFF1F3326 : UiHelper.COLOR_BTN,
                    UiHelper.COLOR_BTN_FOCUS,
                    0, 44);
            appBtn.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) appBtn.getLayoutParams();
            lp.bottomMargin = UiHelper.dp(this, 8);
            appBtn.setOnClickListener(v -> {
                Set<String> current = store.getWatchedPackages();
                boolean nowChecked;
                if (current.contains(entry.pkg)) {
                    current.remove(entry.pkg);
                    nowChecked = false;
                } else {
                    current.add(entry.pkg);
                    nowChecked = true;
                }
                store.setWatchedPackages(current);
                WatchdogService.refresh(this);
                appBtn.setText(formatAppToggle(entry, nowChecked));
                appBtn.setBackground(UiHelper.buttonBg(
                        this, nowChecked ? 0xFF1F3326 : UiHelper.COLOR_BTN, UiHelper.COLOR_BTN_FOCUS, 10));
            });
            container.addView(appBtn);
        }

        scroll.addView(container);
        setContentView(scroll);
        updateDashboardLabels();
        toggleBtn.requestFocus();
        handler.post(statusRefresh);
    }

    private LinearLayout makeRow(LinearLayout parent) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiHelper.dp(this, 10);
        parent.addView(row, lp);
        return row;
    }

    private TextView addRowButton(LinearLayout row, String label, int bgColor) {
        TextView btn = UiHelper.tvButton(this, label, bgColor, UiHelper.COLOR_BTN_FOCUS, 0, 46);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiHelper.dp(this, 46), 1f);
        if (row.getChildCount() > 0) {
            lp.leftMargin = UiHelper.dp(this, 10);
        }
        btn.setLayoutParams(lp);
        row.addView(btn);
        return btn;
    }

    private void updateDashboardLabels() {
        if (statusTitle == null) return;
        if (!store.isEnabled()) {
            statusTitle.setText("Protection Paused");
            statusTitle.setTextColor(UiHelper.COLOR_WARN);
        } else if (store.isLocked()) {
            statusTitle.setText("YouTube is Currently LOCKED (PIN required)");
            statusTitle.setTextColor(0xFFFF6E6E);
        } else {
            statusTitle.setText("Protection Active — " + GuardStore.formatDuration(store.getRemainingMs()) + " left");
            statusTitle.setTextColor(UiHelper.COLOR_OK);
        }
        String pinMode = store.isDpadPin()
                ? "D-Pad Arrows (Stealth)"
                : ("4-Digit Keypad" + (store.isStealthKeypad() ? " (Highlight Hidden)" : ""));
        statusDetail.setText("Watched: " + GuardStore.formatDuration(store.getWatchedMs())
                + " / " + store.getLimitMinutes() + ":00  •  " + pinMode);

        boolean usageOk = GuardStore.hasUsageAccess(this);
        boolean overlayOk = GuardStore.hasOverlayPermission(this);
        if (usageOk && overlayOk) {
            permStatus.setText("Permissions: Usage Access OK • Display Over Apps OK");
            permStatus.setTextColor(UiHelper.COLOR_OK);
        } else {
            permStatus.setText("Missing permissions: "
                    + (usageOk ? "" : "[Usage Access] ")
                    + (overlayOk ? "" : "[Display Over Apps]"));
            permStatus.setTextColor(0xFFFF6E6E);
        }

        if (remoteStatus != null) {
            if (!store.isRemotePaired()) {
                remoteStatus.setText("WebApp Approval: Not connected (TV PIN only)");
                remoteStatus.setTextColor(UiHelper.COLOR_TEXT_MUTED);
            } else {
                String err = store.getLastSyncError();
                if (err != null && !err.isEmpty()) {
                    remoteStatus.setText("WebApp (" + store.getRemoteUrl() + "): Offline — " + err);
                    remoteStatus.setTextColor(UiHelper.COLOR_WARN);
                } else {
                    remoteStatus.setText("WebApp Approval: Connected (" + store.getRemoteUrl() + ")");
                    remoteStatus.setTextColor(0xFF64B5F6);
                }
            }
        }
    }

    private void showWebAppSetup() {
        inWebAppSetup = true;
        pairingActive = false;
        handler.removeCallbacks(statusRefresh);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiHelper.COLOR_BG);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = UiHelper.dp(this, 32);
        container.setPadding(pad, UiHelper.dp(this, 24), pad, UiHelper.dp(this, 32));

        TextView header = UiHelper.label(this, 24, Color.WHITE, true);
        header.setText("TrueNAS WebApp Setup");
        container.addView(header);

        TextView sub = UiHelper.label(this, 14, UiHelper.COLOR_TEXT_MUTED, false);
        sub.setText("Pair this TV with your TrueNAS server so you can approve unlocks from your phone or PC.");
        sub.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 16));
        container.addView(sub);

        TextView scanStatus = UiHelper.label(this, 14, 0xFF64B5F6, false);
        scanStatus.setPadding(0, 0, 0, UiHelper.dp(this, 8));
        scanStatus.setVisibility(View.GONE);

        LinearLayout discoveredList = new LinearLayout(this);
        discoveredList.setOrientation(LinearLayout.VERTICAL);

        TextView discoverBtn = UiHelper.tvButton(
                this, "Find TrueNAS Server on Wi-Fi (Auto-Discover)", 0xFF1E3A5F, UiHelper.COLOR_BTN_FOCUS, 0, 48);
        LinearLayout.LayoutParams dlp = (LinearLayout.LayoutParams) discoverBtn.getLayoutParams();
        dlp.bottomMargin = UiHelper.dp(this, 12);
        discoverBtn.setOnClickListener(v -> {
            discoverBtn.setEnabled(false);
            discoverBtn.setText("Scanning local network...");
            scanStatus.setVisibility(View.VISIBLE);
            scanStatus.setText("Listening for TrueNAS YouTube Guard WebApp (UDP 8766)...");
            discoveredList.removeAllViews();
            bgExecutor.execute(() -> {
                List<RemoteClient.DiscoveredServer> found = RemoteClient.discoverServers(2200);
                handler.post(() -> {
                    if (!inWebAppSetup) return;
                    discoverBtn.setEnabled(true);
                    discoverBtn.setText("Find TrueNAS Server on Wi-Fi (Auto-Discover)");
                    if (found.isEmpty()) {
                        scanStatus.setText("No server found automatically. Enter your TrueNAS IP:8765 below.");
                    } else {
                        scanStatus.setText("Select a discovered server to pair:");
                        for (RemoteClient.DiscoveredServer srv : found) {
                            TextView btn = UiHelper.tvButton(
                                    this, srv.name + " (" + srv.url + ")", UiHelper.COLOR_OK, UiHelper.COLOR_BTN_FOCUS, 0, 46);
                            LinearLayout.LayoutParams blp = (LinearLayout.LayoutParams) btn.getLayoutParams();
                            blp.bottomMargin = UiHelper.dp(this, 8);
                            btn.setOnClickListener(clicked -> beginPairingFlow(srv.url, scanStatus));
                            discoveredList.addView(btn);
                        }
                        if (discoveredList.getChildCount() > 0) {
                            discoveredList.getChildAt(0).requestFocus();
                        }
                    }
                });
            });
        });
        container.addView(discoverBtn);
        container.addView(scanStatus);
        container.addView(discoveredList);

        TextView urlLabel = UiHelper.label(this, 14, Color.WHITE, true);
        urlLabel.setText("Or enter TrueNAS Server URL / IP (default port 8765):");
        urlLabel.setPadding(0, UiHelper.dp(this, 10), 0, UiHelper.dp(this, 6));
        container.addView(urlLabel);

        EditText urlInput = new EditText(this);
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setTextColor(Color.WHITE);
        urlInput.setHintTextColor(0xFF7B859E);
        urlInput.setHint("e.g. 192.168.1.50 or http://truenas.local:8765");
        urlInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        urlInput.setBackground(UiHelper.roundBox(this, 0xFF0E121D, 10, 1, 0x55FFFFFF));
        int inputPad = UiHelper.dp(this, 14);
        urlInput.setPadding(inputPad, inputPad, inputPad, inputPad);
        String existingUrl = store.getRemoteUrl();
        if (!existingUrl.isEmpty()) {
            urlInput.setText(existingUrl);
        }
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ulp.bottomMargin = UiHelper.dp(this, 12);
        container.addView(urlInput, ulp);

        LinearLayout actionRow = makeRow(container);
        TextView pairBtn = addRowButton(actionRow, "Connect & Get Pair Code", UiHelper.COLOR_OK);
        pairBtn.setOnClickListener(v -> beginPairingFlow(urlInput.getText().toString(), scanStatus));

        if (store.isRemotePaired()) {
            TextView disconnectBtn = addRowButton(actionRow, "Disconnect WebApp", UiHelper.COLOR_ACCENT);
            disconnectBtn.setOnClickListener(v -> {
                store.clearRemoteConfig();
                WatchdogService.refresh(this);
                Toast.makeText(this, "Disconnected from TrueNAS WebApp", Toast.LENGTH_SHORT).show();
                showDashboard();
            });
        }

        TextView backBtn = addRowButton(actionRow, "Back", UiHelper.COLOR_BTN_SECONDARY);
        backBtn.setOnClickListener(v -> showDashboard());

        scroll.addView(container);
        setContentView(scroll);
        discoverBtn.requestFocus();
    }

    private void beginPairingFlow(String rawUrl, TextView statusLabel) {
        String normalized = RemoteClient.normalizeBaseUrl(rawUrl);
        if (normalized.isEmpty()) {
            statusLabel.setVisibility(View.VISIBLE);
            statusLabel.setText("Please enter your TrueNAS server IP or URL.");
            return;
        }
        String deviceId = store.getOrCreateDeviceId();
        String deviceName = store.getDeviceName();
        String pairCode = String.format(Locale.US, "%06d", new SecureRandom().nextInt(1_000_000));

        statusLabel.setVisibility(View.VISIBLE);
        statusLabel.setText("Contacting " + normalized + "...");

        bgExecutor.execute(() -> {
            RemoteClient.PairResult res = RemoteClient.requestPairing(normalized, deviceId, deviceName, pairCode);
            handler.post(() -> {
                if (!inWebAppSetup) return;
                if (!res.ok) {
                    statusLabel.setText("Could not reach " + normalized + ": " + res.error);
                    return;
                }
                if ("paired".equals(res.status) && !res.deviceToken.isEmpty()) {
                    completePairing(normalized, res.deviceToken);
                } else {
                    showPairingCodeScreen(normalized, deviceId, pairCode);
                }
            });
        });
    }

    private void showPairingCodeScreen(String baseUrl, String deviceId, String pairCode) {
        pairingActive = true;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(UiHelper.roundBox(this, UiHelper.COLOR_CARD, 18, 1, 0x33FFFFFF));
        int pad = UiHelper.dp(this, 26);
        card.setPadding(pad, pad, pad, pad);

        TextView title = UiHelper.label(this, 22, Color.WHITE, true);
        title.setText("Pair With TrueNAS WebApp");
        card.addView(title);

        TextView sub = UiHelper.label(this, 14, UiHelper.COLOR_TEXT_MUTED, false);
        sub.setText("Open " + baseUrl + " in your browser and approve this code:");
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, UiHelper.dp(this, 8), 0, UiHelper.dp(this, 16));
        card.addView(sub);

        String formattedCode = pairCode.substring(0, 3) + " " + pairCode.substring(3);
        TextView codeView = UiHelper.label(this, 36, UiHelper.COLOR_OK, true);
        codeView.setText(formattedCode);
        codeView.setGravity(Gravity.CENTER);
        codeView.setBackground(UiHelper.roundBox(this, 0xFF0E121D, 12, 1, 0x44FFFFFF));
        codeView.setPadding(UiHelper.dp(this, 28), UiHelper.dp(this, 14), UiHelper.dp(this, 28), UiHelper.dp(this, 14));
        card.addView(codeView);

        TextView pollStatus = UiHelper.label(this, 13, 0xFF64B5F6, false);
        pollStatus.setText("Waiting for approval in WebApp...");
        pollStatus.setPadding(0, UiHelper.dp(this, 14), 0, UiHelper.dp(this, 14));
        card.addView(pollStatus);

        TextView cancelBtn = UiHelper.tvButton(
                this, "Cancel", UiHelper.COLOR_BTN_SECONDARY, UiHelper.COLOR_BTN_FOCUS, 220, 42);
        cancelBtn.setOnClickListener(v -> {
            pairingActive = false;
            showWebAppSetup();
        });
        card.addView(cancelBtn);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(UiHelper.COLOR_BG);
        root.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        setContentView(root);
        cancelBtn.requestFocus();

        Runnable pollPair = new Runnable() {
            @Override
            public void run() {
                if (!pairingActive) return;
                bgExecutor.execute(() -> {
                    RemoteClient.PairResult res = RemoteClient.pollPairingStatus(baseUrl, deviceId, pairCode);
                    handler.post(() -> {
                        if (!pairingActive) return;
                        if ("paired".equals(res.status) && !res.deviceToken.isEmpty()) {
                            completePairing(baseUrl, res.deviceToken);
                            return;
                        }
                        if ("rejected".equals(res.status)) {
                            pairingActive = false;
                            Toast.makeText(MainActivity.this, "Pairing rejected in WebApp", Toast.LENGTH_LONG).show();
                            showWebAppSetup();
                            return;
                        }
                        if (!res.ok) {
                            pollStatus.setText("Waiting (" + res.error + ")...");
                        }
                        handler.postDelayed(this, 2000L);
                    });
                });
            }
        };
        handler.postDelayed(pollPair, 1500L);
    }

    private void completePairing(String baseUrl, String deviceToken) {
        pairingActive = false;
        inWebAppSetup = false;
        store.setRemoteConfig(baseUrl, deviceToken);
        WatchdogService.startIfReady(this);
        WatchdogService.syncNow(this);
        Toast.makeText(this, "Paired with TrueNAS WebApp!", Toast.LENGTH_LONG).show();
        showDashboard();
    }

    private void openSafeSettings(String action) {
        openSafeSettings(action, null);
    }

    private void openSafeSettings(String action, Uri data) {
        try {
            Intent i = data == null ? new Intent(action) : new Intent(action, data);
            startActivity(i);
        } catch (RuntimeException e) {
            Toast.makeText(this, "Open Settings manually to grant permission", Toast.LENGTH_LONG).show();
        }
    }

    private static int cycleOption(int[] options, int current) {
        for (int i = 0; i < options.length; i++) {
            if (options[i] == current) {
                return options[(i + 1) % options.length];
            }
        }
        return options[0];
    }

    private static String formatAppToggle(AppEntry entry, boolean checked) {
        return (checked ? "[LOCKED TIMER]  " : "[OFF]  ") + entry.label + "  (" + entry.pkg + ")";
    }

    private List<AppEntry> loadInstalledVideoApps() {
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> apps = pm.getInstalledApplications(0);
        List<AppEntry> result = new ArrayList<>();
        String selfPkg = getPackageName();
        Set<String> watched = store.getWatchedPackages();

        for (ApplicationInfo ai : apps) {
            if (ai.packageName.equals(selfPkg)) continue;
            boolean isUserApp = (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
            boolean isPriority = PRIORITY_PACKAGES.contains(ai.packageName);
            boolean isWatched = watched.contains(ai.packageName);
            if (!isUserApp && !isPriority && !isWatched) continue;
            String label = pm.getApplicationLabel(ai).toString();
            int rank = PRIORITY_PACKAGES.indexOf(ai.packageName);
            result.add(new AppEntry(ai.packageName, label, rank >= 0 ? rank : 100));
        }
        Collections.sort(result, Comparator.comparingInt((AppEntry a) -> a.rank).thenComparing(a -> a.label));
        return result;
    }

    private static final class AppEntry {
        final String pkg;
        final String label;
        final int rank;

        AppEntry(String pkg, String label, int rank) {
            this.pkg = pkg;
            this.label = label;
            this.rank = rank;
        }
    }
}
