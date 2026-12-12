// SPDX-License-Identifier: GPL-3.0-only
package au.internal.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Concept B ("The Energy Lens"): native Canvas live power flow card styled in Home's Look theme.
 * Shows a glowing GRID node with rolling sparkline on the left, flowing via smooth proportional
 * Bezier ribbons (with gently drifting light particles) to the top active circuits/devices + Other.
 */
public final class EnergyLensView extends View {
    static final int MODE_LIVE = 0, MODE_TODAY = 1, MODE_YESTERDAY = 2;
    private static final int MODE_COUNT = 3;
    static final long SORT_INTERVAL_MS = 5_000L;
    private static final long REORDER_ANIM_MS = 650L;
    private static final long RESIZE_ANIM_MS = 350L;
    private static final String OTHER_KEY = "\u0000other";
    private static final int[] FLOW_DARK = {
            0xFFE8A849, 0xFFD96B52, 0xFF64C4C8, 0xFF9B8CE8,
            0xFF6CC07E, 0xFFE07BA8, 0xFF5BA4E6, 0xFF7D8FA8
    };
    private static final int[] FLOW_LIGHT = {
            0xFFB86B14, 0xFFB8432E, 0xFF1F7E84, 0xFF6B59B8,
            0xFF2E8547, 0xFFB04372, 0xFF2869A8, 0xFF5D6B7A
    };

    private static final class RowAnim {
        float fromSlot, toSlot;
        float fromLeftMid = Float.NaN, toLeftMid = Float.NaN;
        float fromShare, toShare;
        float fromAlpha, toAlpha;
        long startMs;
        long durationMs;

        float progress(long now) {
            if (durationMs <= 0L) return 1f;
            float t = (now - startMs) / (float) durationMs;
            return easeInOutCubic(t);
        }

        void snap() {
            fromSlot = toSlot;
            fromShare = toShare;
            fromAlpha = toAlpha;
            if (!Float.isNaN(toLeftMid)) fromLeftMid = toLeftMid;
            durationMs = 0L;
        }
    }

    private Look look = Look.TWILIGHT;
    private EnergyClient.Snapshot snap;
    private boolean animate = true;
    private int mode = MODE_LIVE;
    private long testNowMs = -1L;

    private final List<EnergyClient.Flow> liveFlows = new ArrayList<>();
    private final Map<String, RowAnim> rowAnims = new HashMap<>();
    private final Map<String, Integer> colorSlotByKey = new HashMap<>();
    private long lastSortMs = -1L;

    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ribbonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint capPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint particlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sparkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF cardRect = new RectF();
    private final RectF capRect = new RectF();
    private final Path ribbonPath = new Path();
    private final Path edgePath = new Path();
    private final Path sparkPath = new Path();

    private Typeface tfRegular = Typeface.DEFAULT;
    private Typeface tfMedium = Typeface.DEFAULT;
    private Typeface tfSemiBold = Typeface.DEFAULT_BOLD;

    public EnergyLensView(Context c) { super(c); init(c); }
    public EnergyLensView(Context c, AttributeSet a) { super(c, a); init(c); }
    public EnergyLensView(Context c, AttributeSet a, int defStyle) { super(c, a, defStyle); init(c); }

    private void init(Context c) {
        try {
            tfRegular = c.getResources().getFont(R.font.inter_regular);
            tfMedium = c.getResources().getFont(R.font.inter_medium);
            tfSemiBold = c.getResources().getFont(R.font.inter_semibold);
        } catch (RuntimeException ignored) { }

        borderPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStyle(Paint.Style.STROKE);
        ribbonPaint.setStyle(Paint.Style.FILL);
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeCap(Paint.Cap.ROUND);
        capPaint.setStyle(Paint.Style.FILL);
        sparkPaint.setStyle(Paint.Style.STROKE);
        sparkPaint.setStrokeCap(Paint.Cap.ROUND);
        sparkPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setLook(Look l) {
        if (l == null) return;
        this.look = l;
        invalidate();
    }

    void setSnapshot(EnergyClient.Snapshot s) {
        this.snap = s;
        updateLiveFlows(s, nowMs());
        invalidate();
    }

    void setAnimated(boolean on) {
        this.animate = on;
        if (!on) {
            for (RowAnim a : rowAnims.values()) a.snap();
        }
        invalidate();
    }

    void setMode(int m) {
        int next = ((m % MODE_COUNT) + MODE_COUNT) % MODE_COUNT;
        if (next != this.mode) {
            this.mode = next;
            for (RowAnim a : rowAnims.values()) a.snap();
        }
        invalidate();
    }

    int cycleMode() {
        setMode(mode + 1);
        return mode;
    }

    void setTestTimeMs(long ms) {
        this.testNowMs = ms;
    }

    List<EnergyClient.Flow> displayedLiveFlows() {
        return Collections.unmodifiableList(liveFlows);
    }

    float rowSlotForTest(String name) {
        RowAnim a = rowAnims.get(name);
        if (a == null) return -1f;
        float e = a.progress(nowMs());
        return lerp(a.fromSlot, a.toSlot, e);
    }

    int colorSlotForTest(String name) {
        Integer slot = colorSlotByKey.get(name);
        return slot != null ? slot : -1;
    }

    private long nowMs() {
        return testNowMs >= 0L ? testNowMs : SystemClock.uptimeMillis();
    }

    private static String flowKey(EnergyClient.Flow f) {
        return f.isOther ? OTHER_KEY : f.name;
    }

    private void updateLiveFlows(EnergyClient.Snapshot s, long now) {
        if (s == null || s.flows == null || s.flows.isEmpty()) {
            liveFlows.clear();
            rowAnims.clear();
            colorSlotByKey.clear();
            lastSortMs = -1L;
            return;
        }

        int cap = Math.min(8, s.flows.size());
        List<EnergyClient.Flow> incomingNonOther = new ArrayList<>(cap);
        EnergyClient.Flow incomingOther = null;
        for (int i = 0; i < cap; i++) {
            EnergyClient.Flow f = s.flows.get(i);
            if (f.isOther) {
                if (incomingOther == null) incomingOther = f;
            } else {
                incomingNonOther.add(f);
            }
        }

        boolean firstLoad = liveFlows.isEmpty() || lastSortMs < 0L;
        boolean dueForSort = firstLoad || !animate || (now - lastSortMs >= SORT_INTERVAL_MS);

        List<EnergyClient.Flow> nextOrder = new ArrayList<>(cap);
        if (dueForSort) {
            Map<String, Integer> prevIdx = new HashMap<>();
            for (int i = 0; i < liveFlows.size(); i++) {
                prevIdx.put(flowKey(liveFlows.get(i)), i);
            }
            Collections.sort(incomingNonOther, (a, b) -> {
                int cmp = Float.compare(b.watts, a.watts);
                if (cmp != 0) return cmp;
                int ia = prevIdx.containsKey(a.name) ? prevIdx.get(a.name) : Integer.MAX_VALUE;
                int ib = prevIdx.containsKey(b.name) ? prevIdx.get(b.name) : Integer.MAX_VALUE;
                return Integer.compare(ia, ib);
            });
            nextOrder.addAll(incomingNonOther);
            if (incomingOther != null) nextOrder.add(incomingOther);
            lastSortMs = now;
        } else {
            Map<String, EnergyClient.Flow> byName = new HashMap<>();
            for (EnergyClient.Flow f : incomingNonOther) byName.put(f.name, f);
            Set<String> matched = new HashSet<>();

            List<EnergyClient.Flow> slots = new ArrayList<>();
            for (EnergyClient.Flow old : liveFlows) {
                if (old.isOther) continue;
                EnergyClient.Flow fresh = byName.get(old.name);
                if (fresh != null) {
                    slots.add(fresh);
                    matched.add(old.name);
                } else {
                    slots.add(null);
                }
            }

            List<EnergyClient.Flow> newcomers = new ArrayList<>();
            for (EnergyClient.Flow f : incomingNonOther) {
                if (!matched.contains(f.name)) newcomers.add(f);
            }
            Collections.sort(newcomers, (a, b) -> Float.compare(b.watts, a.watts));

            int ni = 0;
            for (int i = 0; i < slots.size(); i++) {
                if (slots.get(i) == null && ni < newcomers.size()) {
                    slots.set(i, newcomers.get(ni++));
                }
            }
            for (EnergyClient.Flow f : slots) {
                if (f != null) nextOrder.add(f);
            }
            while (ni < newcomers.size()) {
                nextOrder.add(newcomers.get(ni++));
            }
            if (incomingOther != null) nextOrder.add(incomingOther);
        }

        // Maintain stable per-device colors across re-sorts, reusing freed palette slots.
        int maxNamedColors = FLOW_DARK.length - 1;
        Set<String> activeKeys = new HashSet<>();
        for (EnergyClient.Flow f : nextOrder) activeKeys.add(flowKey(f));
        colorSlotByKey.keySet().retainAll(activeKeys);

        boolean[] usedColor = new boolean[maxNamedColors];
        for (Map.Entry<String, Integer> e : colorSlotByKey.entrySet()) {
            int idx = e.getValue();
            if (idx >= 0 && idx < maxNamedColors) usedColor[idx] = true;
        }
        for (int i = 0; i < nextOrder.size(); i++) {
            EnergyClient.Flow f = nextOrder.get(i);
            if (f.isOther) continue;
            String key = flowKey(f);
            if (!colorSlotByKey.containsKey(key)) {
                int free = -1;
                for (int c = 0; c < maxNamedColors; c++) {
                    if (!usedColor[c]) {
                        free = c;
                        break;
                    }
                }
                if (free < 0) free = i % maxNamedColors;
                usedColor[free] = true;
                colorSlotByKey.put(key, free);
            }
        }

        liveFlows.clear();
        liveFlows.addAll(nextOrder);

        // Compute target normalized slots & shares and update per-row animations.
        int count = liveFlows.size();
        float totalVal = 0f;
        for (int i = 0; i < count; i++) totalVal += Math.max(0f, liveFlows.get(i).watts);
        totalVal = Math.max(0.01f, Math.max(totalVal, s.gridW));

        rowAnims.keySet().retainAll(activeKeys);
        for (int i = 0; i < count; i++) {
            EnergyClient.Flow f = liveFlows.get(i);
            String key = flowKey(f);
            float targetSlot = count == 1 ? 0.5f : (i / (float) (count - 1));
            float targetShare = Math.max(0f, f.watts) / totalVal;
            RowAnim a = rowAnims.get(key);
            if (a == null) {
                a = new RowAnim();
                a.fromSlot = targetSlot;
                a.toSlot = targetSlot;
                a.fromShare = targetShare;
                a.toShare = targetShare;
                if (firstLoad || !animate) {
                    a.fromAlpha = 1f;
                    a.toAlpha = 1f;
                    a.durationMs = 0L;
                } else {
                    a.fromAlpha = 0f;
                    a.toAlpha = 1f;
                    a.startMs = now;
                    a.durationMs = REORDER_ANIM_MS;
                }
                rowAnims.put(key, a);
            } else if (!animate) {
                a.fromSlot = a.toSlot = targetSlot;
                a.fromShare = a.toShare = targetShare;
                a.fromAlpha = a.toAlpha = 1f;
                a.fromLeftMid = a.toLeftMid = Float.NaN;
                a.durationMs = 0L;
            } else {
                float e = a.progress(now);
                float curSlot = lerp(a.fromSlot, a.toSlot, e);
                float curShare = lerp(a.fromShare, a.toShare, e);
                float curAlpha = lerp(a.fromAlpha, a.toAlpha, e);
                float curLeftMid = (Float.isNaN(a.fromLeftMid) || Float.isNaN(a.toLeftMid))
                        ? a.fromLeftMid
                        : lerp(a.fromLeftMid, a.toLeftMid, e);

                boolean slotChanged = Math.abs(targetSlot - a.toSlot) > 0.001f;
                long remaining = Math.max(0L, (a.startMs + a.durationMs) - now);
                long dur = slotChanged ? REORDER_ANIM_MS : Math.max(RESIZE_ANIM_MS, remaining);

                a.fromSlot = curSlot;
                a.toSlot = targetSlot;
                a.fromShare = curShare;
                a.toShare = targetShare;
                a.fromAlpha = curAlpha;
                a.toAlpha = 1f;
                a.fromLeftMid = curLeftMid;
                a.toLeftMid = Float.NaN;
                a.startMs = now;
                a.durationMs = dur;
            }
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        for (RowAnim a : rowAnims.values()) {
            a.fromLeftMid = Float.NaN;
            a.toLeftMid = Float.NaN;
        }
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int hMode = MeasureSpec.getMode(heightSpec);
        int h = MeasureSpec.getSize(heightSpec);
        int wantH = Math.round(w * 9f / 16f);
        if (hMode == MeasureSpec.EXACTLY) {
            setMeasuredDimension(w, h);
        } else if (hMode == MeasureSpec.AT_MOST) {
            setMeasuredDimension(w, Math.min(h, wantH));
        } else {
            setMeasuredDimension(w, wantH);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        float radius = 12f * d;
        float pad = 1.5f * d;
        cardRect.set(pad, pad, w - pad, h - pad);

        boolean light = look.light;
        int cardBg = light ? withAlpha(look.tile, 225) : withAlpha(look.tile, 195);
        int borderCol = light ? 0x26000000 : 0x22FFFFFF;

        cardPaint.setColor(cardBg);
        canvas.drawRoundRect(cardRect, radius, radius, cardPaint);

        borderPaint.setColor(borderCol);
        borderPaint.setStrokeWidth(1f * d);
        canvas.drawRoundRect(cardRect, radius, radius, borderPaint);

        float marginX = w * 0.052f;
        float headerY = h * 0.100f;

        boolean isKwh = (mode == MODE_TODAY || mode == MODE_YESTERDAY);
        String headerTitle = mode == MODE_TODAY ? "TODAY'S ENERGY"
                : (mode == MODE_YESTERDAY ? "YESTERDAY'S ENERGY" : "LIVE POWER");

        // Top-left header + 3 subtle view-cycle indicator dots
        textPaint.setTypeface(tfSemiBold);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(10.0f * d);
        textPaint.setLetterSpacing(0.10f);
        textPaint.setColor(look.muted);
        canvas.drawText(headerTitle, marginX, headerY, textPaint);

        float titleW = textPaint.measureText(headerTitle);
        float dotY = headerY - 3.3f * d;
        float dotX0 = marginX + titleW + 10f * d;
        for (int p = 0; p < MODE_COUNT; p++) {
            particlePaint.setColor(p == mode ? (light ? 0xFFB86B14 : 0xFFE8A849) : withAlpha(look.muted, 95));
            canvas.drawCircle(dotX0 + p * 7.5f * d, dotY, (p == mode ? 2.4f : 1.7f) * d, particlePaint);
        }

        // Top-right header: today kWh + $ (on Live view) or live W + $/hr (on Today/Yesterday views)
        textPaint.setTypeface(tfRegular);
        textPaint.setTextAlign(Paint.Align.RIGHT);
        textPaint.setLetterSpacing(0.01f);
        if (snap != null && snap.connected) {
            if (!isKwh && snap.todayKwh >= 0f) {
                String todayTag = snap.todayAud >= 0f
                        ? String.format(Locale.ROOT, "%.1f kWh · $%.2f today", snap.todayKwh, snap.todayAud)
                        : String.format(Locale.ROOT, "%.1f kWh today", snap.todayKwh);
                canvas.drawText(todayTag, w - marginX, headerY, textPaint);
            } else if (isKwh) {
                String liveW = snap.gridW >= 1000f
                        ? String.format(Locale.ROOT, "Now %.2f kW", snap.gridW / 1000f)
                        : String.format(Locale.ROOT, "Now %.0f W", snap.gridW);
                String liveTag = snap.burnAudHr >= 0f
                        ? String.format(Locale.ROOT, "%s · $%.2f/hr", liveW, snap.burnAudHr)
                        : liveW;
                canvas.drawText(liveTag, w - marginX, headerY, textPaint);
            } else {
                canvas.drawText("Home Assistant", w - marginX, headerY, textPaint);
            }
        }

        if (snap == null || (!snap.connected && snap.flows.isEmpty())) {
            textPaint.setTypeface(tfMedium);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(14f * d);
            textPaint.setLetterSpacing(0f);
            textPaint.setColor(look.muted);
            String msg = snap != null && snap.status != null ? snap.status : "Connecting to energy feed…";
            canvas.drawText(msg, w * 0.5f, h * 0.55f, textPaint);
            return;
        }

        EnergyClient.Period period = mode == MODE_TODAY ? snap.today
                : (mode == MODE_YESTERDAY ? snap.yesterday : null);
        if (isKwh && period == null) {
            textPaint.setTypeface(tfMedium);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(13f * d);
            textPaint.setLetterSpacing(0f);
            textPaint.setColor(look.muted);
            canvas.drawText("No history available yet", w * 0.5f, h * 0.55f, textPaint);
            return;
        }

        int[] palette = light ? FLOW_LIGHT : FLOW_DARK;
        int gridAccent = mode == MODE_TODAY ? palette[2] : (mode == MODE_YESTERDAY ? palette[3] : palette[0]);

        // Geometry
        float cx = w * 0.210f;
        float cy = h * 0.545f;
        float nodeR = Math.min(w * 0.130f, h * 0.250f);

        // Soft ambient glow behind the left circle
        glowPaint.setShader(new RadialGradient(
                cx, cy, nodeR * 1.65f,
                new int[]{withAlpha(gridAccent, light ? 42 : 68), withAlpha(gridAccent, 0)},
                new float[]{0.35f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, nodeR * 1.65f, glowPaint);
        glowPaint.setShader(null);

        // Draw up to 8 proportional filled Sankey Bezier bands (top 7 + Other)
        List<EnergyClient.Flow> flows = isKwh ? period.flows : liveFlows;
        int count = Math.min(8, flows.size());
        float totalVal = 0f;
        for (int i = 0; i < count; i++) totalVal += Math.max(0f, flows.get(i).watts);
        totalVal = Math.max(0.01f, Math.max(totalVal, isKwh ? period.totalKwh : snap.gridW));

        boolean compact = count >= 6;
        boolean hasFlowAud = false;
        for (int i = 0; i < count; i++) {
            if (flows.get(i).aud >= 0f) {
                hasFlowAud = true;
                break;
            }
        }
        float endX = compact ? (hasFlowAud ? w * 0.505f : w * 0.595f) : (hasFlowAud ? w * 0.640f : w * 0.708f);
        float capW = 3.5f * d;
        float labelX = endX + capW + 8f * d;
        float rightEdgeX = w - marginX;
        float topY = compact ? h * 0.185f : (count >= 5 ? h * 0.215f : h * 0.250f);
        float botY = compact ? h * 0.905f : (count >= 5 ? h * 0.875f : h * 0.845f);
        float rowPitch = count > 1 ? (botY - topY) / (count - 1) : h * 0.50f;

        // Allocate true proportional band heights so big loads look like lush rivers and tiny loads like delicate threads
        float minBand = (compact ? 1.8f : 2.0f) * d;
        float leftGap = (compact ? 1.2f : 1.5f) * d;
        float leftBudget = Math.max(count * minBand, Math.min(nodeR * 1.66f, h * 0.58f) - (count - 1) * leftGap);
        float maxRightBand = Math.min(h * 0.44f, rowPitch * 0.82f);

        float[] targetLeftH = new float[count];
        float[] targetLeftMid = new float[count];
        float sumLeft = 0f;
        for (int i = 0; i < count; i++) {
            float share = Math.max(0f, flows.get(i).watts) / totalVal;
            float lh = minBand + share * Math.max(0f, leftBudget - count * minBand);
            targetLeftH[i] = lh;
            sumLeft += lh;
        }
        float curLeftY = cy - (sumLeft + (count - 1) * leftGap) * 0.5f;
        for (int i = 0; i < count; i++) {
            targetLeftMid[i] = curLeftY + targetLeftH[i] * 0.5f;
            curLeftY += targetLeftH[i] + leftGap;
        }

        // Stack all bands cleanly top-to-bottom emerging from behind the GRID circle's right hemisphere
        float startX = cx + nodeR * 0.68f;
        long now = nowMs();
        float phase = (animate && !isKwh) ? ((now % 4_200L) / 4_200f) : 0.35f;

        // Draw bottom-to-top so higher-ranked flows glide cleanly on top when overtaking during a re-sort
        for (int i = count - 1; i >= 0; i--) {
            EnergyClient.Flow flow = flows.get(i);
            int colorIdx;
            if (flow.isOther) {
                colorIdx = palette.length - 1;
            } else if (!isKwh) {
                Integer slotObj = colorSlotByKey.get(flowKey(flow));
                colorIdx = slotObj != null ? Math.min(slotObj, palette.length - 2) : Math.min(i, palette.length - 2);
            } else {
                colorIdx = Math.min(i, palette.length - 2);
            }
            int col = palette[colorIdx];

            float tY = count == 1 ? 0.5f : (i / (float) (count - 1));
            float share = Math.max(0f, flow.watts) / totalVal;
            float y0Mid = targetLeftMid[i];
            float rowAlpha = 1f;

            if (!isKwh) {
                RowAnim a = rowAnims.get(flowKey(flow));
                if (a != null) {
                    if (Float.isNaN(a.toLeftMid)) {
                        a.toLeftMid = targetLeftMid[i];
                        if (Float.isNaN(a.fromLeftMid)) a.fromLeftMid = targetLeftMid[i];
                    }
                    float e = animate ? a.progress(now) : 1f;
                    tY = lerp(a.fromSlot, a.toSlot, e);
                    share = lerp(a.fromShare, a.toShare, e);
                    y0Mid = lerp(a.fromLeftMid, a.toLeftMid, e);
                    rowAlpha = lerp(a.fromAlpha, a.toAlpha, e);
                }
            }

            float lh = minBand + share * Math.max(0f, leftBudget - count * minBand);
            float rh = Math.min(maxRightBand, Math.max(minBand, lh * 1.15f));
            float targetY = topY + (botY - topY) * tY;

            float y0Top = y0Mid - lh * 0.5f;
            float y0Bot = y0Mid + lh * 0.5f;

            float y1Top = targetY - rh * 0.5f;
            float y1Bot = targetY + rh * 0.5f;

            float ctrl1X = startX + (endX - startX) * 0.46f;
            float ctrl2X = startX + (endX - startX) * 0.56f;

            // Filled proportional Sankey ribbon
            ribbonPath.reset();
            ribbonPath.moveTo(startX, y0Top);
            ribbonPath.cubicTo(ctrl1X, y0Top, ctrl2X, y1Top, endX, y1Top);
            ribbonPath.lineTo(endX, y1Bot);
            ribbonPath.cubicTo(ctrl2X, y1Bot, ctrl1X, y0Bot, startX, y0Bot);
            ribbonPath.close();

            ribbonPaint.setShader(new LinearGradient(
                    startX, y0Mid, endX, targetY,
                    withAlpha(col, Math.round((light ? 95 : 115) * rowAlpha)),
                    withAlpha(col, Math.round((light ? 175 : 195) * rowAlpha)),
                    Shader.TileMode.CLAMP));
            canvas.drawPath(ribbonPath, ribbonPaint);
            ribbonPaint.setShader(null);

            // Subtle crisp top sheen edge
            edgePath.reset();
            edgePath.moveTo(startX, y0Top);
            edgePath.cubicTo(ctrl1X, y0Top, ctrl2X, y1Top, endX, y1Top);
            edgePaint.setStrokeWidth(1.0f * d);
            edgePaint.setColor(withAlpha(light ? col : Color.WHITE, Math.round((light ? 120 : 70) * rowAlpha)));
            canvas.drawPath(edgePath, edgePaint);

            // Colored vertical Sankey end-cap bar beside the label (like HA Energy Flow)
            float capHalf = Math.max(rh * 0.5f, (compact ? 6.5f : 9f) * d);
            capRect.set(endX, targetY - capHalf, endX + capW, targetY + capHalf);
            capPaint.setColor(withAlpha(col, Math.round(235 * rowAlpha)));
            canvas.drawRoundRect(capRect, 1.8f * d, 1.8f * d, capPaint);

            // Gently drifting luminous particles along the band centerline on Live Power view
            if (!isKwh && flow.watts >= 1f) {
                int dots = share > 0.35f ? 3 : 2;
                float dotR = Math.max(1.3f * d, Math.min(2.8f * d, rh * 0.14f));
                for (int k = 0; k < dots; k++) {
                    float u = (phase + (k / (float) dots) + colorIdx * 0.17f) % 1f;
                    float px = cubic(startX, ctrl1X, ctrl2X, endX, u);
                    float py = cubic(y0Mid, y0Mid, targetY, targetY, u);
                    float fade = (float) Math.sin(u * Math.PI);
                    particlePaint.setColor(withAlpha(Color.WHITE, Math.round(215 * fade * rowAlpha)));
                    canvas.drawCircle(px, py, dotR, particlePaint);
                }
            }

            // Right-hand label + value (+ optional per-entry $/hr or $ cost)
            String valText = isKwh ? formatKwh(flow.watts) : formatWatts(flow.watts);
            String audText = flow.aud >= 0f
                    ? (isKwh ? formatAud(flow.aud) : formatAudHr(flow.aud))
                    : null;
            int softCol = scaleAlpha(look.soft, rowAlpha);
            int mutedCol = scaleAlpha(look.muted, rowAlpha);
            int valCol = scaleAlpha(col, rowAlpha);
            if (compact) {
                textPaint.setTypeface(tfRegular);
                textPaint.setTextAlign(Paint.Align.LEFT);
                textPaint.setTextSize((hasFlowAud ? 10.0f : 10.5f) * d);
                textPaint.setLetterSpacing(0f);
                textPaint.setColor(softCol);
                canvas.drawText(ellipsize(flow.name, hasFlowAud ? 16 : 15), labelX, targetY + 3.6f * d, textPaint);

                textPaint.setFontFeatureSettings("tnum");
                if (hasFlowAud) {
                    float audColW = (isKwh ? 39f : 48f) * d;
                    textPaint.setTypeface(tfSemiBold);
                    textPaint.setTextAlign(Paint.Align.RIGHT);
                    textPaint.setTextSize(10.8f * d);
                    textPaint.setColor(valCol);
                    canvas.drawText(valText, rightEdgeX - audColW, targetY + 3.7f * d, textPaint);

                    if (audText != null) {
                        textPaint.setTypeface(tfMedium);
                        textPaint.setTextSize(9.8f * d);
                        textPaint.setColor(mutedCol);
                        canvas.drawText(audText, rightEdgeX, targetY + 3.6f * d, textPaint);
                    }
                } else {
                    textPaint.setTypeface(tfSemiBold);
                    textPaint.setTextAlign(Paint.Align.RIGHT);
                    textPaint.setTextSize(11.5f * d);
                    textPaint.setColor(valCol);
                    canvas.drawText(valText, rightEdgeX, targetY + 3.8f * d, textPaint);
                }
                textPaint.setFontFeatureSettings(null);
            } else {
                float labelSize = count >= 5 ? 9.5f : 10.5f;
                float valSize = count >= 5 ? 13.0f : 14.5f;
                float labelOff = count >= 5 ? 2.5f : 4f;
                float valOff = count >= 5 ? 11.5f : 13.5f;

                textPaint.setTypeface(tfRegular);
                textPaint.setTextAlign(Paint.Align.LEFT);
                textPaint.setTextSize(labelSize * d);
                textPaint.setLetterSpacing(0f);
                textPaint.setColor(softCol);
                canvas.drawText(ellipsize(flow.name, 16), labelX, targetY - labelOff * d, textPaint);

                textPaint.setTypeface(tfSemiBold);
                textPaint.setTextSize(valSize * d);
                textPaint.setFontFeatureSettings("tnum");
                textPaint.setColor(valCol);
                canvas.drawText(valText, labelX, targetY + valOff * d, textPaint);
                if (audText != null) {
                    float vw = textPaint.measureText(valText);
                    textPaint.setTypeface(tfMedium);
                    textPaint.setTextSize((valSize - 2.5f) * d);
                    textPaint.setColor(mutedCol);
                    canvas.drawText(" · " + audText, labelX + vw, targetY + valOff * d, textPaint);
                }
                textPaint.setFontFeatureSettings(null);
            }
        }

        // Left node circle fill + crisp ring
        cardPaint.setColor(light ? look.tile : 0xFF141B24);
        canvas.drawCircle(cx, cy, nodeR, cardPaint);

        ringPaint.setColor(withAlpha(gridAccent, 230));
        ringPaint.setStrokeWidth(2.0f * d);
        canvas.drawCircle(cx, cy, nodeR, ringPaint);

        // Node micro-label
        boolean hasBurn = !isKwh && snap.burnAudHr >= 0f;
        boolean hasPeriodAud = isKwh && period.totalAud >= 0f;
        String nodeLabel = mode == MODE_TODAY ? "TODAY" : (mode == MODE_YESTERDAY ? "YESTERDAY" : "GRID");
        textPaint.setTypeface(tfMedium);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(9.0f * d);
        textPaint.setLetterSpacing(0.11f);
        textPaint.setColor(look.muted);
        canvas.drawText(nodeLabel, cx, cy - nodeR * (hasBurn ? 0.45f : 0.36f), textPaint);

        // Main figure inside circle
        String mainNum, mainUnit;
        if (isKwh) {
            mainNum = String.format(Locale.ROOT, "%.1f", period.totalKwh);
            mainUnit = " kWh";
        } else if (snap.gridW >= 1000f) {
            mainNum = String.format(Locale.ROOT, "%.2f", snap.gridW / 1000f);
            mainUnit = " kW";
        } else {
            mainNum = String.format(Locale.ROOT, "%.0f", snap.gridW);
            mainUnit = " W";
        }
        textPaint.setTypeface(tfSemiBold);
        textPaint.setLetterSpacing(0f);
        textPaint.setFontFeatureSettings("tnum");
        float numSize = nodeR * (isKwh ? 0.40f : (hasBurn ? 0.40f : 0.44f));
        float unitSize = nodeR * 0.22f;
        textPaint.setTextSize(numSize);
        textPaint.setColor(look.text);
        float numW = textPaint.measureText(mainNum);
        textPaint.setTextSize(unitSize);
        float unitW = textPaint.measureText(mainUnit);
        float startTextX = cx - (numW + unitW) * 0.5f;
        float mainY = cy + nodeR * (hasBurn ? -0.02f : (hasPeriodAud ? 0.08f : 0.14f));

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(numSize);
        canvas.drawText(mainNum, startTextX, mainY, textPaint);
        textPaint.setTextSize(unitSize);
        textPaint.setColor(look.soft);
        canvas.drawText(mainUnit, startTextX + numW, mainY - nodeR * 0.02f, textPaint);

        // Burn rate ($/hr) on Live view or daily $ cost on Today/Yesterday views
        if (hasBurn) {
            boolean isPeak = "Peak".equalsIgnoreCase(snap.tariffPeriod);
            String burnText = String.format(Locale.ROOT, "$%.2f/hr", snap.burnAudHr);
            textPaint.setTypeface(tfSemiBold);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(nodeR * 0.22f);
            textPaint.setColor(isPeak ? palette[1] : gridAccent);
            canvas.drawText(burnText, cx, cy + nodeR * 0.26f, textPaint);
        } else if (hasPeriodAud) {
            String costText = String.format(Locale.ROOT, "$%.2f", period.totalAud);
            textPaint.setTypeface(tfSemiBold);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(nodeR * 0.28f);
            textPaint.setColor(gridAccent);
            canvas.drawText(costText, cx, cy + nodeR * 0.46f, textPaint);
        }
        textPaint.setFontFeatureSettings(null);

        // Rolling sparkline inside the lower third of the GRID circle (on Live view)
        float[] hist = snap.historyW;
        if (!isKwh && hist != null && hist.length >= 2) {
            float min = Float.MAX_VALUE, max = Float.MIN_VALUE;
            for (float v : hist) {
                if (v < min) min = v;
                if (v > max) max = v;
            }
            float span = Math.max(80f, max - min);
            float sx0 = cx - nodeR * (hasBurn ? 0.54f : 0.62f);
            float sx1 = cx + nodeR * (hasBurn ? 0.54f : 0.62f);
            float syTop = cy + nodeR * (hasBurn ? 0.43f : 0.36f);
            float syBot = cy + nodeR * (hasBurn ? 0.67f : 0.64f);
            sparkPath.reset();
            for (int i = 0; i < hist.length; i++) {
                float x = sx0 + (sx1 - sx0) * (i / (float) (hist.length - 1));
                float norm = (hist[i] - min) / span;
                float y = syBot - norm * (syBot - syTop);
                if (i == 0) sparkPath.moveTo(x, y);
                else sparkPath.lineTo(x, y);
            }
            sparkPaint.setColor(withAlpha(gridAccent, 200));
            sparkPaint.setStrokeWidth(1.5f * d);
            canvas.drawPath(sparkPath, sparkPaint);
        }

        if (animate && !isKwh && isAttachedToWindow() && getVisibility() == VISIBLE) {
            postInvalidateOnAnimation();
        }
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float easeInOutCubic(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        if (t < 0.5f) return 4f * t * t * t;
        float u = -2f * t + 2f;
        return 1f - (u * u * u) * 0.5f;
    }

    private static int scaleAlpha(int color, float factor) {
        if (factor >= 0.999f) return color;
        int a = Math.round(((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, factor)));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    private static float cubic(float p0, float p1, float p2, float p3, float t) {
        float u = 1f - t;
        return u * u * u * p0 + 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t * p3;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((Math.max(0, Math.min(255, alpha))) << 24);
    }

    private static String formatWatts(float w) {
        if (w >= 1000f) return String.format(Locale.ROOT, "%,.0f W", w);
        return String.format(Locale.ROOT, "%.0f W", w);
    }

    private static String formatKwh(float kwh) {
        if (kwh >= 10f) return String.format(Locale.ROOT, "%.1f kWh", kwh);
        return String.format(Locale.ROOT, "%.2f kWh", kwh);
    }

    private static String formatAud(float aud) {
        return String.format(Locale.ROOT, "$%.2f", aud);
    }

    private static String formatAudHr(float audHr) {
        if (audHr < 0.005f) return "<1c/hr";
        return String.format(Locale.ROOT, "$%.2f/hr", audHr);
    }

    private static String ellipsize(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
