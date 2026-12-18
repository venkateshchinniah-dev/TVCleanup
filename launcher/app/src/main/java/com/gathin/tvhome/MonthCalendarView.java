package com.gathin.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * A large, frosted-glass two-month calendar widget showing current and next month side by side.
 * Within each Gregorian month, dates are color-coded by Tamil solar month and paired with an
 * explicit legend (e.g. "ஐப்பசி 1–16 · கார்த்திகை 17–30") so month boundaries are clear at a glance.
 */
public class MonthCalendarView extends View {

    // Alternating high-contrast colors per Tamil month index (even = Sky Blue, odd = Warm Amber),
    // so a shared Tamil month keeps the exact same color across adjacent Gregorian months.
    private static final int COLOR_EVEN_TEXT = 0xFF8BE9FD;
    private static final int COLOR_EVEN_BG   = 0x248BE9FD;
    private static final int COLOR_ODD_TEXT  = 0xFFFFCA80;
    private static final int COLOR_ODD_BG    = 0x24FFCA80;

    private final Paint headerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint legendPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint weekdayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint datePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cellBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint todayBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint todayTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float density;
    private final String[] weekdays = new String[]{"S", "M", "T", "W", "T", "F", "S"};

    private int currentYear = -1;
    private int currentMonth = -1;
    private int currentDay = -1;

    private final MonthData currentMonthData = new MonthData();
    private final MonthData nextMonthData = new MonthData();

    private BroadcastReceiver timeReceiver;

    private static final class MonthData {
        String title = "";
        int startOffset = 0;
        TamilCalendar.MonthSpan tamilSpan;
    }

    public MonthCalendarView(Context context) {
        this(context, null);
    }

    public MonthCalendarView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public MonthCalendarView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;

        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        headerPaint.setTextAlign(Paint.Align.CENTER);
        headerPaint.setTextSize(14f * density);
        headerPaint.setColor(0xFFFFD700);
        headerPaint.setTypeface(UiFont.get(context, R.string.font_medium));
        headerPaint.setLetterSpacing(0.10f);
        headerPaint.setShadowLayer(3f * density, 0, 1.5f * density, 0xB3000000);

        legendPaint.setTextAlign(Paint.Align.LEFT);
        legendPaint.setTextSize(10f * density);
        legendPaint.setShadowLayer(2f * density, 0, 1f * density, 0x99000000);

        weekdayPaint.setTextAlign(Paint.Align.CENTER);
        weekdayPaint.setTextSize(10.5f * density);
        weekdayPaint.setColor(0xB8FFFFFF);
        weekdayPaint.setTypeface(UiFont.get(context, R.string.font_medium));
        weekdayPaint.setShadowLayer(2f * density, 0, 1f * density, 0x80000000);

        datePaint.setTextAlign(Paint.Align.CENTER);
        datePaint.setTextSize(11.5f * density);
        datePaint.setTypeface(UiFont.get(context, R.string.font_medium));
        datePaint.setShadowLayer(2f * density, 0, 1f * density, 0x80000000);

        cellBgPaint.setStyle(Paint.Style.FILL);

        todayBgPaint.setStyle(Paint.Style.FILL);
        todayBgPaint.setColor(0xFF30D158);
        todayBgPaint.setShadowLayer(4f * density, 0, 1.5f * density, 0x80000000);

        todayTextPaint.setTextAlign(Paint.Align.CENTER);
        todayTextPaint.setTextSize(11.5f * density);
        todayTextPaint.setColor(0xFFFFFFFF);
        todayTextPaint.setTypeface(UiFont.get(context, R.string.font_medium));

        dividerPaint.setColor(0x28FFFFFF);
        dividerPaint.setStrokeWidth(1f * density);

        updateCalendar();
    }

    public void updateCalendar() {
        Calendar cal = Calendar.getInstance();
        int y = cal.get(Calendar.YEAR);
        int m = cal.get(Calendar.MONTH);
        int d = cal.get(Calendar.DAY_OF_MONTH);

        if (y != currentYear || m != currentMonth || d != currentDay) {
            currentYear = y;
            currentMonth = m;
            currentDay = d;

            SimpleDateFormat sdf = new SimpleDateFormat("MMMM yyyy", Locale.getDefault());
            fillMonthData(cal, sdf, currentMonthData);

            Calendar nextCal = (Calendar) cal.clone();
            nextCal.set(Calendar.DAY_OF_MONTH, 1);
            nextCal.add(Calendar.MONTH, 1);
            fillMonthData(nextCal, sdf, nextMonthData);

            invalidate();
        }
    }

    private static void fillMonthData(Calendar source, SimpleDateFormat sdf, MonthData out) {
        Calendar cal = (Calendar) source.clone();
        cal.set(Calendar.DAY_OF_MONTH, 1);
        out.title = sdf.format(cal.getTime()).toUpperCase(Locale.getDefault());
        out.startOffset = cal.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY;
        out.tamilSpan = TamilCalendar.monthSpan(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int defaultW = Math.round(472f * density);
        int defaultH = Math.round(176f * density);
        int w = resolveSize(defaultW, widthMeasureSpec);
        int h = resolveSize(defaultH, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (timeReceiver == null) {
            timeReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    updateCalendar();
                }
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_TIME_TICK);
            filter.addAction(Intent.ACTION_DATE_CHANGED);
            filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            filter.addAction(Intent.ACTION_TIME_CHANGED);
            getContext().registerReceiver(timeReceiver, filter);
        }
        updateCalendar();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (timeReceiver != null) {
            try {
                getContext().unregisterReceiver(timeReceiver);
            } catch (Exception ignored) {}
            timeReceiver = null;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        if (currentMonthData.tamilSpan == null || currentMonthData.tamilSpan.daysInMonth <= 0) return;

        float w = getWidth();
        float h = getHeight();
        float outerPadX = 12f * density;
        float centerGap = 16f * density;
        float panelW = (w - 2f * outerPadX - centerGap) / 2f;

        drawMonth(canvas, currentMonthData, outerPadX, panelW, currentDay);

        float divX = w / 2f;
        canvas.drawLine(divX, 12f * density, divX, h - 12f * density, dividerPaint);

        drawMonth(canvas, nextMonthData, outerPadX + panelW + centerGap, panelW, -1);
    }

    private void drawMonth(Canvas canvas, MonthData data, float leftX, float panelW, int highlightDay) {
        float colW = panelW / 7f;
        float centerX = leftX + panelW / 2f;
        TamilCalendar.MonthSpan span = data.tamilSpan;

        // 1. Header: Month and Year (e.g. NOVEMBER 2026)
        canvas.drawText(data.title, centerX, 20f * density, headerPaint);

        // 2. Color-coded Tamil month legend with date ranges (e.g. "ஐப்பசி 1-16   கார்த்திகை 17-30")
        drawTamilLegend(canvas, span, centerX, 34f * density);

        // 3. Weekday initials (S M T W T F S)
        float weekdayY = 50f * density;
        for (int i = 0; i < 7; i++) {
            float cx = leftX + i * colW + colW / 2f;
            canvas.drawText(weekdays[i], cx, weekdayY, weekdayPaint);
        }

        // 4. Days grid (6 rows fit cleanly in y = 58..166dp)
        float startY = 58f * density;
        float rowH = 18f * density;
        float pillRx = 6f * density;
        float halfPillW = Math.min(colW * 0.44f, 12.5f * density);
        float halfPillH = 7.8f * density;
        float todayRadius = 8.8f * density;

        Paint.FontMetrics dateFm = datePaint.getFontMetrics();
        float dateOffset = (dateFm.descent + dateFm.ascent) / 2f;

        Paint.FontMetrics todayFm = todayTextPaint.getFontMetrics();
        float todayOffset = (todayFm.descent + todayFm.ascent) / 2f;

        for (int day = 1; day <= span.daysInMonth; day++) {
            int index = data.startOffset + (day - 1);
            int col = index % 7;
            int row = index / 7;

            float cx = leftX + col * colW + colW / 2f;
            float cy = startY + row * rowH + rowH / 2f;

            int tamilIdx = span.dayMonthIndex[day];
            boolean isEven = (tamilIdx & 1) == 0;

            if (day == highlightDay) {
                canvas.drawCircle(cx, cy, todayRadius, todayBgPaint);
                canvas.drawText(String.valueOf(day), cx, cy - todayOffset, todayTextPaint);
            } else {
                cellBgPaint.setColor(isEven ? COLOR_EVEN_BG : COLOR_ODD_BG);
                canvas.drawRoundRect(
                        cx - halfPillW, cy - halfPillH,
                        cx + halfPillW, cy + halfPillH,
                        pillRx, pillRx, cellBgPaint);
                datePaint.setColor(isEven ? COLOR_EVEN_TEXT : COLOR_ODD_TEXT);
                canvas.drawText(String.valueOf(day), cx, cy - dateOffset, datePaint);
            }
        }
    }

    private void drawTamilLegend(Canvas canvas, TamilCalendar.MonthSpan span, float centerX, float baselineY) {
        if (span.secondIndex < 0) {
            String single = TamilCalendar.monthName(span.firstIndex) + " 1\u2013" + span.daysInMonth;
            float w = legendPaint.measureText(single);
            legendPaint.setColor((span.firstIndex & 1) == 0 ? COLOR_EVEN_TEXT : COLOR_ODD_TEXT);
            canvas.drawText(single, centerX - w / 2f, baselineY, legendPaint);
            return;
        }

        String part1 = TamilCalendar.monthName(span.firstIndex) + " 1\u2013" + span.firstEndDay;
        String sep = "  \u00B7  ";
        String part2 = TamilCalendar.monthName(span.secondIndex) + " " + span.secondStartDay + "\u2013" + span.daysInMonth;

        float w1 = legendPaint.measureText(part1);
        float ws = legendPaint.measureText(sep);
        float w2 = legendPaint.measureText(part2);
        float x = centerX - (w1 + ws + w2) / 2f;

        legendPaint.setColor((span.firstIndex & 1) == 0 ? COLOR_EVEN_TEXT : COLOR_ODD_TEXT);
        canvas.drawText(part1, x, baselineY, legendPaint);

        legendPaint.setColor(0x88FFFFFF);
        canvas.drawText(sep, x + w1, baselineY, legendPaint);

        legendPaint.setColor((span.secondIndex & 1) == 0 ? COLOR_EVEN_TEXT : COLOR_ODD_TEXT);
        canvas.drawText(part2, x + w1 + ws, baselineY, legendPaint);
    }
}
