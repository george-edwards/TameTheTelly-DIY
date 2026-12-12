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

import java.util.List;
import java.util.Locale;

/**
 * Concept B ("The Energy Lens"): native Canvas live power flow card styled in Home's Look theme.
 * Shows a glowing GRID node with rolling sparkline on the left, flowing via smooth proportional
 * Bezier ribbons (with gently drifting light particles) to the top active circuits/devices + Other.
 */
public final class EnergyLensView extends View {
    static final int MODE_LIVE = 0, MODE_TODAY = 1, MODE_YESTERDAY = 2;
    private static final int MODE_COUNT = 3;
    private static final int[] FLOW_DARK = {
            0xFFE8A849, 0xFFD96B52, 0xFF64C4C8, 0xFF9B8CE8,
            0xFF6CC07E, 0xFFE07BA8, 0xFF5BA4E6, 0xFF7D8FA8
    };
    private static final int[] FLOW_LIGHT = {
            0xFFB86B14, 0xFFB8432E, 0xFF1F7E84, 0xFF6B59B8,
            0xFF2E8547, 0xFFB04372, 0xFF2869A8, 0xFF5D6B7A
    };

    private Look look = Look.TWILIGHT;
    private EnergyClient.Snapshot snap;
    private boolean animate = true;
    private int mode = MODE_LIVE;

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
        invalidate();
    }

    void setAnimated(boolean on) {
        this.animate = on;
        invalidate();
    }

    void setMode(int m) {
        this.mode = ((m % MODE_COUNT) + MODE_COUNT) % MODE_COUNT;
        invalidate();
    }

    int cycleMode() {
        setMode(mode + 1);
        return mode;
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
        List<EnergyClient.Flow> flows = isKwh ? period.flows : snap.flows;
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

        float[] leftH = new float[count];
        float[] rightH = new float[count];
        float sumLeft = 0f;
        for (int i = 0; i < count; i++) {
            float share = Math.max(0f, flows.get(i).watts) / totalVal;
            float lh = minBand + share * Math.max(0f, leftBudget - count * minBand);
            leftH[i] = lh;
            sumLeft += lh;
            // Right end scales proportionally up to rowPitch * 0.82 (never collides with neighbours)
            rightH[i] = Math.min(maxRightBand, Math.max(minBand, lh * 1.15f));
        }

        // Stack all bands cleanly top-to-bottom emerging from behind the GRID circle's right hemisphere
        float startX = cx + nodeR * 0.68f;
        float curLeftY = cy - (sumLeft + (count - 1) * leftGap) * 0.5f;
        float phase = (animate && !isKwh) ? ((SystemClock.uptimeMillis() % 4_200L) / 4_200f) : 0.35f;

        for (int i = 0; i < count; i++) {
            EnergyClient.Flow flow = flows.get(i);
            int col = flow.isOther ? palette[palette.length - 1] : palette[Math.min(i, palette.length - 2)];
            float tY = count == 1 ? 0.5f : (i / (float) (count - 1));
            float targetY = topY + (botY - topY) * tY;

            float y0Top = curLeftY;
            float y0Bot = curLeftY + leftH[i];
            float y0Mid = (y0Top + y0Bot) * 0.5f;
            curLeftY = y0Bot + leftGap;

            float y1Top = targetY - rightH[i] * 0.5f;
            float y1Bot = targetY + rightH[i] * 0.5f;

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
                    withAlpha(col, light ? 95 : 115),
                    withAlpha(col, light ? 175 : 195),
                    Shader.TileMode.CLAMP));
            canvas.drawPath(ribbonPath, ribbonPaint);
            ribbonPaint.setShader(null);

            // Subtle crisp top sheen edge
            edgePath.reset();
            edgePath.moveTo(startX, y0Top);
            edgePath.cubicTo(ctrl1X, y0Top, ctrl2X, y1Top, endX, y1Top);
            edgePaint.setStrokeWidth(1.0f * d);
            edgePaint.setColor(withAlpha(light ? col : Color.WHITE, light ? 120 : 70));
            canvas.drawPath(edgePath, edgePaint);

            // Colored vertical Sankey end-cap bar beside the label (like HA Energy Flow)
            float capHalf = Math.max(rightH[i] * 0.5f, (compact ? 6.5f : 9f) * d);
            capRect.set(endX, targetY - capHalf, endX + capW, targetY + capHalf);
            capPaint.setColor(withAlpha(col, 235));
            canvas.drawRoundRect(capRect, 1.8f * d, 1.8f * d, capPaint);

            // Gently drifting luminous particles along the band centerline on Live Power view
            if (!isKwh && flow.watts >= 1f) {
                float share = flow.watts / totalVal;
                int dots = share > 0.35f ? 3 : 2;
                float dotR = Math.max(1.3f * d, Math.min(2.8f * d, rightH[i] * 0.14f));
                for (int k = 0; k < dots; k++) {
                    float u = (phase + (k / (float) dots) + i * 0.17f) % 1f;
                    float px = cubic(startX, ctrl1X, ctrl2X, endX, u);
                    float py = cubic(y0Mid, y0Mid, targetY, targetY, u);
                    float fade = (float) Math.sin(u * Math.PI);
                    particlePaint.setColor(withAlpha(Color.WHITE, Math.round(215 * fade)));
                    canvas.drawCircle(px, py, dotR, particlePaint);
                }
            }

            // Right-hand label + value (+ optional per-entry $/hr or $ cost)
            String valText = isKwh ? formatKwh(flow.watts) : formatWatts(flow.watts);
            String audText = flow.aud >= 0f
                    ? (isKwh ? formatAud(flow.aud) : formatAudHr(flow.aud))
                    : null;
            if (compact) {
                textPaint.setTypeface(tfRegular);
                textPaint.setTextAlign(Paint.Align.LEFT);
                textPaint.setTextSize((hasFlowAud ? 10.0f : 10.5f) * d);
                textPaint.setLetterSpacing(0f);
                textPaint.setColor(look.soft);
                canvas.drawText(ellipsize(flow.name, hasFlowAud ? 16 : 15), labelX, targetY + 3.6f * d, textPaint);

                textPaint.setFontFeatureSettings("tnum");
                if (hasFlowAud) {
                    float audColW = (isKwh ? 39f : 48f) * d;
                    textPaint.setTypeface(tfSemiBold);
                    textPaint.setTextAlign(Paint.Align.RIGHT);
                    textPaint.setTextSize(10.8f * d);
                    textPaint.setColor(col);
                    canvas.drawText(valText, rightEdgeX - audColW, targetY + 3.7f * d, textPaint);

                    if (audText != null) {
                        textPaint.setTypeface(tfMedium);
                        textPaint.setTextSize(9.8f * d);
                        textPaint.setColor(look.muted);
                        canvas.drawText(audText, rightEdgeX, targetY + 3.6f * d, textPaint);
                    }
                } else {
                    textPaint.setTypeface(tfSemiBold);
                    textPaint.setTextAlign(Paint.Align.RIGHT);
                    textPaint.setTextSize(11.5f * d);
                    textPaint.setColor(col);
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
                textPaint.setColor(look.soft);
                canvas.drawText(ellipsize(flow.name, 16), labelX, targetY - labelOff * d, textPaint);

                textPaint.setTypeface(tfSemiBold);
                textPaint.setTextSize(valSize * d);
                textPaint.setFontFeatureSettings("tnum");
                textPaint.setColor(col);
                canvas.drawText(valText, labelX, targetY + valOff * d, textPaint);
                if (audText != null) {
                    float vw = textPaint.measureText(valText);
                    textPaint.setTypeface(tfMedium);
                    textPaint.setTextSize((valSize - 2.5f) * d);
                    textPaint.setColor(look.muted);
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
