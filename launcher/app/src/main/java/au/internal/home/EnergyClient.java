// SPDX-License-Identifier: GPL-3.0-only
package au.internal.home;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lightweight background poller for Home Assistant live power readings (/api/states).
 * Produces a clean Snapshot for EnergyLensView: whole-house Grid watts, optional daily kWh,
 * top 3 active circuits/devices + "Other" remainder, and a rolling sparkline buffer.
 */
final class EnergyClient {
    static final long POLL_MS = 1_000L;
    private static final int MAX_HISTORY = 120;
    private static final int MAX_NAMED_FLOWS = 7;

    static final class Flow {
        final String name;
        final float watts; // or kWh when inside a Period
        final float aud;   // AUD/hr on Live view, AUD on Period view; < 0 when unavailable
        final boolean isOther;
        Flow(String name, float watts, boolean isOther) {
            this(name, watts, -1f, isOther);
        }
        Flow(String name, float watts, float aud, boolean isOther) {
            this.name = name;
            this.watts = Math.max(0f, watts);
            this.aud = aud;
            this.isOther = isOther;
        }
    }

    static final class Period {
        final float totalKwh;
        final float totalAud; // < 0 when unavailable
        final List<Flow> flows;
        Period(float totalKwh, List<Flow> flows) {
            this(totalKwh, -1f, flows);
        }
        Period(float totalKwh, float totalAud, List<Flow> flows) {
            this.totalKwh = Math.max(0f, totalKwh);
            this.totalAud = totalAud;
            this.flows = flows;
        }
    }

    static final class Snapshot {
        final float gridW;
        final float burnAudHr; // < 0 when unavailable
        final String tariffPeriod; // e.g. "Peak" / "Off-Peak", or null
        final float todayKwh; // < 0 when unavailable
        final float todayAud; // < 0 when unavailable
        final List<Flow> flows;
        final Period today;
        final Period yesterday;
        final float[] historyW;
        final boolean connected;
        final String status;

        Snapshot(float gridW, float todayKwh, List<Flow> flows, float[] historyW, boolean connected, String status) {
            this(gridW, -1f, null, todayKwh, -1f, flows, null, null, historyW, connected, status);
        }

        Snapshot(float gridW, float todayKwh, List<Flow> flows, Period today, Period yesterday,
                 float[] historyW, boolean connected, String status) {
            this(gridW, -1f, null, todayKwh, today != null ? today.totalAud : -1f,
                    flows, today, yesterday, historyW, connected, status);
        }

        Snapshot(float gridW, float burnAudHr, String tariffPeriod, float todayKwh, float todayAud,
                 List<Flow> flows, Period today, Period yesterday,
                 float[] historyW, boolean connected, String status) {
            this.gridW = Math.max(0f, gridW);
            this.burnAudHr = burnAudHr;
            this.tariffPeriod = tariffPeriod;
            this.todayKwh = todayKwh;
            this.todayAud = todayAud;
            this.flows = flows;
            this.today = today;
            this.yesterday = yesterday;
            this.historyW = historyW;
            this.connected = connected;
            this.status = status;
        }

        static Snapshot sample() {
            List<Flow> f = new ArrayList<>();
            f.add(new Flow("Hot Water", 1400f, 0.22f, false));
            f.add(new Flow("Cooktop & Oven", 620f, 0.15f, false));
            f.add(new Flow("Air Conditioner", 410f, 0.10f, false));
            f.add(new Flow("Server Rack", 180f, 0.04f, false));
            f.add(new Flow("Fridge", 115f, 0.03f, false));
            f.add(new Flow("Loungeroom Fan", 42f, 0.01f, false));
            f.add(new Flow("Kitchen Light L", 24f, 0.01f, false));
            f.add(new Flow("Other", 189f, 0.05f, true));
            List<Flow> tf = new ArrayList<>();
            tf.add(new Flow("Hot Water", 6.4f, 1.01f, false));
            tf.add(new Flow("Air Conditioner", 3.1f, 0.96f, false));
            tf.add(new Flow("Server Rack", 2.1f, 0.58f, false));
            tf.add(new Flow("Cooktop & Oven", 1.8f, 0.69f, false));
            tf.add(new Flow("Fridge", 1.1f, 0.30f, false));
            tf.add(new Flow("Other", 0.8f, 0.16f, true));
            List<Flow> yf = new ArrayList<>();
            yf.add(new Flow("Hot Water", 8.2f, 1.29f, false));
            yf.add(new Flow("Air Conditioner", 4.6f, 1.48f, false));
            yf.add(new Flow("Server Rack", 2.5f, 0.71f, false));
            yf.add(new Flow("Dishwasher", 1.9f, 0.62f, false));
            yf.add(new Flow("Fridge", 1.4f, 0.39f, false));
            yf.add(new Flow("Other", 2.4f, 0.96f, true));
            float[] hist = new float[]{
                    1950f, 2020f, 1980f, 2150f, 2320f, 2260f, 2410f, 2550f,
                    2440f, 2390f, 2510f, 2460f, 2380f, 2490f, 2420f, 2980f
            };
            return new Snapshot(2980f, 0.82f, "Off-Peak", 15.3f, 4.65f, f,
                    new Period(15.3f, 4.65f, tf), new Period(21.0f, 6.40f, yf), hist, true, null);
        }
    }

    interface Listener {
        void onEnergy(Snapshot snapshot);
    }

    private final HomeConfig cfg;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float[] ring = new float[MAX_HISTORY];
    private int ringCount = 0;
    private int ringHead = 0;
    private volatile boolean running;
    private Thread worker;

    EnergyClient(HomeConfig cfg, Listener listener) {
        this.cfg = cfg;
        this.listener = listener;
    }

    void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::loop, "energy-poll");
        worker.setDaemon(true);
        worker.start();
    }

    void stop() {
        running = false;
        Thread t = worker;
        worker = null;
        if (t != null) t.interrupt();
    }

    private void loop() {
        while (running) {
            Snapshot snap = pollOnce();
            if (running && snap != null) main.post(() -> listener.onEnergy(snap));
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private Snapshot pollOnce() {
        String baseUrl = cfg.haUrl();
        String token = cfg.haToken();
        if (baseUrl.isEmpty()) {
            return new Snapshot(0f, -1f, Collections.emptyList(), new float[0], false, "Configure live energy URL");
        }
        boolean directHa = !token.isEmpty();
        String urlStr = directHa
                ? ((baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl) + "/api/states")
                : baseUrl;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(4_000);
            conn.setReadTimeout(5_000);
            if (directHa) conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code != 200) {
                return new Snapshot(0f, -1f, Collections.emptyList(), copyHistory(), false, "Energy HTTP " + code);
            }
            String body = readAll(conn.getInputStream());
            return directHa ? parseStates(body) : parseCompactJson(body);
        } catch (Exception e) {
            return new Snapshot(0f, -1f, Collections.emptyList(), copyHistory(), false, "Connecting to energy feed…");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Parse a compact read-only proxy payload: {"grid_w": ..., "burn_aud_hr": ..., "today_kwh": ..., "today_aud": ..., "flows": [...], "today": {...}, "yesterday": {...}}. */
    private Snapshot parseCompactJson(String body) throws Exception {
        JSONObject obj = new JSONObject(body);
        float gridW = Math.max(0f, (float) obj.optDouble("grid_w", 0.0));
        float burnAudHr = obj.has("burn_aud_hr") && !obj.isNull("burn_aud_hr")
                ? (float) obj.optDouble("burn_aud_hr", -1.0) : -1f;
        String tariffPeriod = obj.has("tariff_period") && !obj.isNull("tariff_period")
                ? obj.optString("tariff_period", null) : null;
        float todayKwh = obj.has("today_kwh") && !obj.isNull("today_kwh")
                ? (float) obj.optDouble("today_kwh", -1.0) : -1f;
        float todayAud = obj.has("today_aud") && !obj.isNull("today_aud")
                ? (float) obj.optDouble("today_aud", -1.0) : -1f;
        List<Flow> flows = parseFlowArray(obj.optJSONArray("flows"), "watts", "aud_hr");
        Period today = parsePeriod(obj.optJSONObject("today"));
        Period yesterday = parsePeriod(obj.optJSONObject("yesterday"));
        if (todayKwh < 0f && today != null) todayKwh = today.totalKwh;
        if (todayAud < 0f && today != null) todayAud = today.totalAud;
        pushHistory(gridW);
        return new Snapshot(gridW, burnAudHr, tariffPeriod, todayKwh, todayAud, flows, today, yesterday, copyHistory(), true, null);
    }

    private static Period parsePeriod(JSONObject obj) {
        if (obj == null) return null;
        float tot = Math.max(0f, (float) obj.optDouble("total_kwh", 0.0));
        float aud = obj.has("total_aud") && !obj.isNull("total_aud")
                ? (float) obj.optDouble("total_aud", -1.0) : -1f;
        List<Flow> flows = parseFlowArray(obj.optJSONArray("flows"), "kwh", "aud");
        return new Period(tot, aud, flows);
    }

    private static List<Flow> parseFlowArray(JSONArray arr, String valKey, String audKey) {
        List<Flow> flows = new ArrayList<>();
        if (arr == null) return flows;
        for (int i = 0; i < arr.length() && flows.size() < 8; i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("name", "");
            float v = (float) item.optDouble(valKey, item.optDouble("watts", 0.0));
            float aud = item.has(audKey) && !item.isNull(audKey)
                    ? (float) item.optDouble(audKey, -1.0) : -1f;
            boolean isOther = item.optBoolean("other", "Other".equalsIgnoreCase(name));
            if (!name.isEmpty()) flows.add(new Flow(name, v, aud, isOther));
        }
        return flows;
    }

    private Snapshot parseStates(String body) throws Exception {
        JSONArray arr = new JSONArray(body);
        Map<String, Float> wattsByEntity = new HashMap<>();
        Map<String, String> friendlyByEntity = new HashMap<>();
        Map<String, Float> energyByEntity = new HashMap<>();

        String gridEntity = cfg.haGridPower();
        String energyEntity = cfg.haGridEnergy();

        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;
            String eid = obj.optString("entity_id", "");
            if (!eid.startsWith("sensor.")) continue;
            String rawState = obj.optString("state", "");
            if (rawState.isEmpty() || "unavailable".equals(rawState) || "unknown".equals(rawState)) continue;
            JSONObject attrs = obj.optJSONObject("attributes");
            String dc = attrs != null ? attrs.optString("device_class", "") : "";
            String unit = attrs != null ? attrs.optString("unit_of_measurement", "") : "";
            float val;
            try {
                val = Float.parseFloat(rawState);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if ("power".equals(dc) || eid.equals(gridEntity)) {
                if ("kW".equalsIgnoreCase(unit)) val *= 1000f;
                wattsByEntity.put(eid, val);
                if (attrs != null) {
                    String fn = attrs.optString("friendly_name", eid);
                    friendlyByEntity.put(eid, fn.replaceAll("(?i)\\s+power$", "").trim());
                }
            } else if ("energy".equals(dc) || eid.equals(energyEntity)) {
                if ("Wh".equalsIgnoreCase(unit)) val /= 1000f;
                energyByEntity.put(eid, val);
            }
        }

        Float gridObj = wattsByEntity.get(gridEntity);
        float gridW = gridObj != null ? Math.max(0f, gridObj) : 0f;
        float todayKwh = (!energyEntity.isEmpty() && energyByEntity.containsKey(energyEntity))
                ? energyByEntity.get(energyEntity) : -1f;

        Map<String, String> configured = parseDevices(cfg.haEnergyDevices());
        List<Flow> active = new ArrayList<>();
        if (!configured.isEmpty()) {
            for (Map.Entry<String, String> e : configured.entrySet()) {
                Float w = wattsByEntity.get(e.getKey());
                if (w != null && w >= 1f) active.add(new Flow(e.getValue(), w, false));
            }
        } else {
            for (Map.Entry<String, Float> e : wattsByEntity.entrySet()) {
                String eid = e.getKey();
                if (eid.equals(gridEntity) || eid.equals("sensor.master_power") || eid.equals("sensor.cooktop_and_oven_power")) {
                    continue;
                }
                float w = e.getValue();
                if (w >= 5f) active.add(new Flow(friendlyByEntity.getOrDefault(eid, eid), w, false));
            }
        }

        Collections.sort(active, (a, b) -> Float.compare(b.watts, a.watts));
        List<Flow> top = new ArrayList<>();
        float topSum = 0f;
        for (int i = 0; i < Math.min(MAX_NAMED_FLOWS, active.size()); i++) {
            Flow f = active.get(i);
            top.add(f);
            topSum += f.watts;
        }

        // If Grid wasn't configured or is smaller than the sum of sub-meters, keep total coherent.
        float totalW = Math.max(gridW, topSum);
        float otherW = Math.max(0f, totalW - topSum);
        if (otherW >= 1f || top.isEmpty()) {
            top.add(new Flow("Other", otherW, true));
        }

        pushHistory(totalW);
        return new Snapshot(totalW, todayKwh, top, copyHistory(), true, null);
    }

    private static Map<String, String> parseDevices(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        for (String item : raw.split(",")) {
            String s = item.trim();
            if (s.isEmpty()) continue;
            int bar = s.indexOf('|');
            if (bar > 0) {
                out.put(s.substring(0, bar).trim(), s.substring(bar + 1).trim());
            } else {
                out.put(s, s);
            }
        }
        return out;
    }

    private synchronized void pushHistory(float w) {
        ring[ringHead] = w;
        ringHead = (ringHead + 1) % MAX_HISTORY;
        if (ringCount < MAX_HISTORY) ringCount++;
    }

    private synchronized float[] copyHistory() {
        float[] out = new float[ringCount];
        int start = (ringHead - ringCount + MAX_HISTORY) % MAX_HISTORY;
        for (int i = 0; i < ringCount; i++) out[i] = ring[(start + i) % MAX_HISTORY];
        return out;
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
