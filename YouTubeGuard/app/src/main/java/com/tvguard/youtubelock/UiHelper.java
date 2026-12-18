package com.tvguard.youtubelock;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Set;

/** Shared TV UI helpers, D-pad PIN keypad, and app-closing helper. */
final class UiHelper {
    static final int PIN_LENGTH = 4;
    static final int COLOR_BG = 0xFF0B0E16;
    static final int COLOR_CARD = 0xF2151A28;
    static final int COLOR_BTN = 0xFF232B3E;
    static final int COLOR_BTN_FOCUS = 0xFFE53935;
    static final int COLOR_BTN_SECONDARY = 0xFF2A3248;
    static final int COLOR_ACCENT = 0xFFE53935;
    static final int COLOR_TEXT_MUTED = 0xFFB0B8CC;
    static final int COLOR_OK = 0xFF4CAF50;
    static final int COLOR_WARN = 0xFFFFB74D;

    interface PinListener {
        void onPinEntered(String pin);
    }

    private UiHelper() {}

    static int dp(Context ctx, int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    static GradientDrawable roundBox(Context ctx, int fill, int radiusDp, int strokeWidthDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(ctx, radiusDp));
        if (strokeWidthDp > 0) {
            d.setStroke(dp(ctx, strokeWidthDp), strokeColor);
        }
        return d;
    }

    static StateListDrawable buttonBg(Context ctx, int normalColor, int focusedColor, int radiusDp) {
        StateListDrawable states = new StateListDrawable();
        GradientDrawable focused = roundBox(ctx, focusedColor, radiusDp, 2, Color.WHITE);
        GradientDrawable normal = roundBox(ctx, normalColor, radiusDp, 1, 0x33FFFFFF);
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_pressed}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    /** Stealth keypad button background: identical in normal, focused, and pressed states. */
    static GradientDrawable stealthButtonBg(Context ctx, int fillColor, int radiusDp) {
        return roundBox(ctx, fillColor, radiusDp, 1, 0x33FFFFFF);
    }

    static TextView label(Context ctx, int sp, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    static TextView tvButton(Context ctx, String text, int normalColor, int focusedColor, int widthDp, int heightDp) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setClickable(true);
        btn.setBackground(buttonBg(ctx, normalColor, focusedColor, 10));
        int hPad = dp(ctx, 14);
        btn.setPadding(hPad, 0, hPad, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                widthDp > 0 ? dp(ctx, widthDp) : LinearLayout.LayoutParams.MATCH_PARENT,
                dp(ctx, heightDp));
        btn.setLayoutParams(lp);
        return btn;
    }

    /** Builds a reusable D-pad numeric PIN pad with 4-dot feedback and hardware digit support. */
    static final class PinPad {
        final LinearLayout root;
        final TextView titleView;
        final TextView subtitleView;
        final TextView errorView;
        final View firstKey;
        private final TextView dotsView;
        private final StringBuilder digits = new StringBuilder();
        private final PinListener listener;

        PinPad(Context ctx, boolean stealth, PinListener listener) {
            this.listener = listener;
            root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setGravity(Gravity.CENTER_HORIZONTAL);

            titleView = label(ctx, 21, Color.WHITE, true);
            titleView.setGravity(Gravity.CENTER);
            root.addView(titleView);

            subtitleView = label(ctx, 13, COLOR_TEXT_MUTED, false);
            subtitleView.setGravity(Gravity.CENTER);
            subtitleView.setPadding(0, dp(ctx, 4), 0, dp(ctx, 10));
            root.addView(subtitleView);

            dotsView = label(ctx, 24, Color.WHITE, true);
            dotsView.setGravity(Gravity.CENTER);
            dotsView.setBackground(roundBox(ctx, 0xFF0E121D, 10, 1, 0x44FFFFFF));
            dotsView.setPadding(dp(ctx, 20), dp(ctx, 8), dp(ctx, 20), dp(ctx, 8));
            LinearLayout.LayoutParams dotsLp = new LinearLayout.LayoutParams(
                    dp(ctx, 224), LinearLayout.LayoutParams.WRAP_CONTENT);
            dotsLp.bottomMargin = dp(ctx, 6);
            root.addView(dotsView, dotsLp);

            errorView = label(ctx, 13, 0xFFFF6E6E, true);
            errorView.setGravity(Gravity.CENTER);
            errorView.setPadding(0, 0, 0, dp(ctx, 6));
            errorView.setVisibility(View.INVISIBLE);
            root.addView(errorView);

            String[][] rows = {
                    {"1", "2", "3"},
                    {"4", "5", "6"},
                    {"7", "8", "9"},
                    {"CLR", "0", "\u232B"}
            };
            View first = null;
            int gap = dp(ctx, 5);
            for (String[] rowKeys : rows) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = gap;
                for (int c = 0; c < rowKeys.length; c++) {
                    String key = rowKeys[c];
                    TextView btn = new TextView(ctx);
                    btn.setText(key);
                    btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, key.length() > 1 ? 13 : 18);
                    btn.setTypeface(Typeface.DEFAULT_BOLD);
                    btn.setTextColor(new ColorStateList(
                            new int[][]{{android.R.attr.state_focused}, {}},
                            new int[]{Color.WHITE, Color.WHITE}));
                    btn.setGravity(Gravity.CENTER);
                    btn.setFocusable(true);
                    btn.setFocusableInTouchMode(true);
                    btn.setClickable(true);
                    btn.setBackground(stealth
                            ? stealthButtonBg(ctx, COLOR_BTN, 8)
                            : buttonBg(ctx, COLOR_BTN, COLOR_BTN_FOCUS, 8));

                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(ctx, 70), dp(ctx, 42));
                    if (c > 0) blp.leftMargin = gap;
                    btn.setLayoutParams(blp);
                    btn.setOnClickListener(v -> handleKeyLabel(key));
                    row.addView(btn);
                    if (first == null) first = btn;
                }
                root.addView(row, rowLp);
            }
            firstKey = first;
            renderDots();
        }

        void resetPrompt(String title, String subtitle) {
            titleView.setText(title);
            subtitleView.setText(subtitle);
            clear();
        }

        void showError(String msg) {
            errorView.setText(msg);
            errorView.setVisibility(View.VISIBLE);
            digits.setLength(0);
            renderDots();
        }

        void clear() {
            digits.setLength(0);
            errorView.setVisibility(View.INVISIBLE);
            renderDots();
        }

        boolean onHardwareKey(int keyCode) {
            if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
                appendDigit(String.valueOf(keyCode - KeyEvent.KEYCODE_0));
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DEL) {
                backspace();
                return true;
            }
            return false;
        }

        private void handleKeyLabel(String key) {
            if ("CLR".equals(key)) {
                clear();
            } else if ("\u232B".equals(key)) {
                backspace();
            } else {
                appendDigit(key);
            }
        }

        private void appendDigit(String d) {
            if (digits.length() >= PIN_LENGTH) return;
            errorView.setVisibility(View.INVISIBLE);
            digits.append(d);
            renderDots();
            if (digits.length() == PIN_LENGTH) {
                String entered = digits.toString();
                listener.onPinEntered(entered);
            }
        }

        private void backspace() {
            if (digits.length() > 0) {
                digits.deleteCharAt(digits.length() - 1);
                renderDots();
            }
        }

        private void renderDots() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < PIN_LENGTH; i++) {
                if (i > 0) sb.append("  ");
                sb.append(i < digits.length() ? '\u25CF' : '\u25CB');
            }
            dotsView.setText(sb.toString());
        }
    }

    /**
     * Stealth D-pad arrow PIN pad: accepts Up/Down/Left/Right sequences with no on-screen cursor
     * movement or highlight. Reveals arrows only when {@code showSymbols} is true (during setup).
     */
    static final class DpadPinPad {
        final LinearLayout root;
        final TextView titleView;
        final TextView subtitleView;
        final TextView errorView;
        private final TextView dotsView;
        private final StringBuilder seq = new StringBuilder();
        private final PinListener listener;
        private boolean showSymbols;

        DpadPinPad(Context ctx, boolean showSymbols, PinListener listener) {
            this.showSymbols = showSymbols;
            this.listener = listener;
            root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setGravity(Gravity.CENTER_HORIZONTAL);

            titleView = label(ctx, 21, Color.WHITE, true);
            titleView.setGravity(Gravity.CENTER);
            root.addView(titleView);

            subtitleView = label(ctx, 13, COLOR_TEXT_MUTED, false);
            subtitleView.setGravity(Gravity.CENTER);
            subtitleView.setPadding(0, dp(ctx, 6), 0, dp(ctx, 14));
            root.addView(subtitleView);

            dotsView = label(ctx, 26, Color.WHITE, true);
            dotsView.setGravity(Gravity.CENTER);
            dotsView.setBackground(roundBox(ctx, 0xFF0E121D, 12, 1, 0x44FFFFFF));
            dotsView.setPadding(dp(ctx, 24), dp(ctx, 14), dp(ctx, 24), dp(ctx, 14));
            LinearLayout.LayoutParams dotsLp = new LinearLayout.LayoutParams(
                    dp(ctx, 260), LinearLayout.LayoutParams.WRAP_CONTENT);
            dotsLp.bottomMargin = dp(ctx, 8);
            root.addView(dotsView, dotsLp);

            errorView = label(ctx, 13, 0xFFFF6E6E, true);
            errorView.setGravity(Gravity.CENTER);
            errorView.setPadding(0, 0, 0, dp(ctx, 8));
            errorView.setVisibility(View.INVISIBLE);
            root.addView(errorView);

            render();
        }

        void resetPrompt(String title, String subtitle, boolean showSymbols) {
            this.showSymbols = showSymbols;
            titleView.setText(title);
            subtitleView.setText(subtitle);
            clear();
        }

        void showError(String msg) {
            errorView.setText(msg);
            errorView.setVisibility(View.VISIBLE);
            seq.setLength(0);
            render();
        }

        void clear() {
            seq.setLength(0);
            errorView.setVisibility(View.INVISIBLE);
            render();
        }

        /** Consumes DPAD_UP/DOWN/LEFT/RIGHT key events before Android moves view focus. */
        boolean handleKeyEvent(KeyEvent event) {
            int code = event.getKeyCode();
            char dir = directionChar(code);
            if (dir == 0) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (seq.length() < PIN_LENGTH) {
                    errorView.setVisibility(View.INVISIBLE);
                    seq.append(dir);
                    render();
                    if (seq.length() == PIN_LENGTH) {
                        listener.onPinEntered(seq.toString());
                    }
                }
            }
            return true;
        }

        private static char directionChar(int keyCode) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_UP: return 'U';
                case KeyEvent.KEYCODE_DPAD_DOWN: return 'D';
                case KeyEvent.KEYCODE_DPAD_LEFT: return 'L';
                case KeyEvent.KEYCODE_DPAD_RIGHT: return 'R';
                default: return 0;
            }
        }

        private static String symbolFor(char c) {
            switch (c) {
                case 'U': return "\u2B06";
                case 'D': return "\u2B07";
                case 'L': return "\u2B05";
                case 'R': return "\u27A1";
                default: return "\u25CF";
            }
        }

        private void render() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < PIN_LENGTH; i++) {
                if (i > 0) sb.append("  ");
                if (i < seq.length()) {
                    sb.append(showSymbols ? symbolFor(seq.charAt(i)) : "\u25CF");
                } else {
                    sb.append("\u25CB");
                }
            }
            dotsView.setText(sb.toString());
        }
    }

    /** Sends the TV to Home so YouTube stops playing immediately, then kills its background process. */
    static void closeWatchedApps(Context context) {
        Context appCtx = context.getApplicationContext();
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        appCtx.startActivity(home);

        Set<String> pkgs = new GuardStore(appCtx).getWatchedPackages();
        Handler h = new Handler(Looper.getMainLooper());
        Runnable killTask = () -> {
            ActivityManager am = appCtx.getSystemService(ActivityManager.class);
            if (am == null) return;
            for (String pkg : pkgs) {
                am.killBackgroundProcesses(pkg);
            }
        };
        h.postDelayed(killTask, 700L);
        h.postDelayed(killTask, 1600L);
    }
}
