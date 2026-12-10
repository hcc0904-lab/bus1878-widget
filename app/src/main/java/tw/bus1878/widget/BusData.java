package tw.bus1878.widget;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 台灣好行（公路客運）網站的即時資料：免申請金鑰。
 * type=4 → 各站到站時間與車輛位置；type=5 → 路線軌跡與站牌座標。
 */
final class BusData {
    private static final String API = "https://www.taiwanbus.tw/eBUSPage/Query/ws/getRData.ashx";
    private static final String REFERER = "https://www.taiwanbus.tw/eBUSPage/Query/QueryResult.aspx?rno=18780&lan=C";
    private static final long GEOMETRY_TTL = 6L * 3600 * 1000;
    private static final Pattern MINUTES = Pattern.compile("^(\\d+)\\s*分");

    static final class Meta {
        final String key, code, dir, title, color;
        final boolean weekendOnly;

        Meta(String key, String code, String dir, String title, String color, boolean weekendOnly) {
            this.key = key; this.code = code; this.dir = dir;
            this.title = title; this.color = color; this.weekendOnly = weekendOnly;
        }

        String shortLabel() { return code + " " + dir; }
    }

    static final Meta[] ROUTES = {
            new Meta("187801", "1878", "往宜蘭", "1878 往宜蘭轉運站", "#0EA5E9", false),
            new Meta("187802", "1878", "往圓山", "1878 往圓山轉運站(玉門)", "#F97316", false),
            new Meta("1878A1", "1878A", "往宜蘭", "1878A 往宜蘭轉運站 [假日]", "#8B5CF6", true),
            new Meta("1878A2", "1878A", "往圓山", "1878A 往圓山轉運站 [假日]", "#EC4899", true),
            new Meta("1878B1", "1878B", "往宜蘭", "1878B 南港→宜蘭轉運站", "#10B981", false),
            new Meta("1878B2", "1878B", "往南港", "1878B 宜蘭→南港轉運站", "#14B8A6", false),
    };

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("bus1878", Context.MODE_PRIVATE);
    }

    // ---------------- 網路 ----------------

    private static JSONObject fetch(int type, String key) throws IOException, JSONException {
        HttpURLConnection h = (HttpURLConnection) new URL(API + "?type=" + type + "&key=" + key).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(12_000);
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36");
        h.setRequestProperty("Referer", REFERER);
        int code = h.getResponseCode();
        if (code != 200) throw new IOException("台灣好行回應錯誤 " + code);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new JSONObject(bo.toString("UTF-8"));
        }
    }

    private static Double num(Object o) {
        if (o == null) return null;
        try {
            double d = Double.parseDouble(o.toString().trim());
            return d == 0 ? null : d;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int toInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    /** 3 分鐘內、即將進站、進站中 → 標成緊急。 */
    static boolean urgent(String ptime) {
        if (ptime == null) return false;
        if (ptime.contains("進站")) return true;
        Matcher m = MINUTES.matcher(ptime.trim());
        return m.find() && toInt(m.group(1), 99) <= 3;
    }

    // ---------------- 即時狀態 ----------------

    static JSONObject parseStatus(Meta m, JSONObject j) throws JSONException {
        JSONArray data = j.optJSONArray("data");
        JSONArray stopInfo = j.optJSONArray("stop");
        JSONArray cars = j.optJSONArray("cars");
        if (data == null) data = new JSONArray();
        if (stopInfo == null) stopInfo = new JSONArray();
        if (cars == null) cars = new JSONArray();

        Map<String, String> addr = new HashMap<>();
        for (int i = 0; i < stopInfo.length(); i++) {
            JSONObject s = stopInfo.getJSONObject(i);
            addr.put(s.optString("sid"), s.optString("addr", ""));
        }

        List<JSONObject> rows = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) rows.add(data.getJSONObject(i));
        Collections.sort(rows, (a, b) -> Integer.compare(
                toInt(a.optString("sequence"), 0), toInt(b.optString("sequence"), 0)));

        JSONArray stops = new JSONArray();
        JSONArray strip = new JSONArray();
        Map<String, Integer> idxByObu = new HashMap<>(), idxByCar = new HashMap<>();
        Set<String> enRoute = new LinkedHashSet<>();
        List<String> details = new ArrayList<>();
        boolean allUnoperated = !rows.isEmpty();
        String firstDepart = null, lastBusNote = null;

        for (int i = 0; i < rows.size(); i++) {
            JSONObject r = rows.get(i);
            String ptime = r.optString("ptime", "").trim();
            String car = r.optString("car", "").trim();
            String obu = r.optString("obu_id", "").trim();
            if (!ptime.contains("未營運")) allUnoperated = false;
            if (firstDepart == null && ptime.contains("發車")) firstDepart = ptime;
            if (lastBusNote == null && ptime.contains("末班")) lastBusNote = ptime;

            JSONObject s = new JSONObject();
            s.put("seq", i + 1);
            s.put("name", r.optString("na", ""));
            s.put("ename", r.optString("ena", ""));
            Double lat = num(r.opt("lat")), lon = num(r.opt("lon"));
            if (lat != null) s.put("lat", lat);
            if (lon != null) s.put("lon", lon);
            s.put("ptime", ptime);
            s.put("is_urgent", urgent(ptime));
            String a = addr.get(r.optString("sid"));
            if (a != null && !a.isEmpty()) s.put("addr", a);
            JSONArray approaching = new JSONArray();
            if (!car.isEmpty()) {
                JSONObject ac = new JSONObject();
                ac.put("car", car);
                ac.put("ptime", ptime);
                ac.put("is_full", r.optBoolean("f", false));
                approaching.put(ac);
                if (!obu.isEmpty()) idxByObu.put(obu, i);
                idxByCar.put(car, i);
                enRoute.add(car);
                // 車在「前一站 → 這一站」之間；進站中就畫在這一站上
                strip.put(Math.max(0, ptime.contains("進站中") ? i : i - 0.5));
                if (details.size() < 2) details.add(s.optString("name") + " " + ptime + "（" + car + "）");
            }
            s.put("approaching_cars", approaching);
            stops.put(s);
        }

        JSONArray buses = new JSONArray();
        for (int i = 0; i < cars.length(); i++) {
            JSONObject c = cars.getJSONObject(i);
            Double lat = num(c.opt("lat")), lon = num(c.opt("lon"));
            if (lat == null || lon == null) continue;
            String car = c.optString("car", "").trim();
            Integer idx = idxByObu.get(c.optString("obu_id", "").trim());
            if (idx == null) idx = idxByCar.get(car);
            JSONObject b = new JSONObject();
            b.put("car", car);
            b.put("lat", lat);
            b.put("lon", lon);
            b.put("is_full", c.optBoolean("f", false));
            if (idx != null) {
                JSONObject s = stops.getJSONObject(idx);
                b.put("next_stop", s.optString("name"));
                b.put("eta", s.optString("ptime"));
                b.put("is_urgent", s.optBoolean("is_urgent"));
            }
            b.put("route_key", m.key);
            b.put("route_code", m.code);
            b.put("short_label", m.shortLabel());
            b.put("route_title", m.title);
            b.put("color", m.color);
            buses.put(b);
            enRoute.add(car);
        }

        int count = enRoute.size();
        String state, text, detail;
        if (count > 0) {
            state = "running"; text = count + " 輛行駛中"; detail = String.join(" · ", details);
        } else if (allUnoperated) {
            state = "unoperated"; text = "今日未營運"; detail = m.weekendOnly ? "假日班次" : "";
        } else if (firstDepart != null) {
            state = "scheduled"; text = firstDepart;
            detail = rows.isEmpty() ? "" : rows.get(0).optString("na", "") + " " + firstDepart;
        } else {
            state = "idle"; text = lastBusNote != null ? lastBusNote : "目前無班次"; detail = "";
        }

        JSONObject o = new JSONObject();
        o.put("key", m.key);
        o.put("code", m.code);
        o.put("direction", m.dir);
        o.put("short_label", m.shortLabel());
        o.put("title", m.title);
        o.put("color", m.color);
        o.put("is_weekend_only", m.weekendOnly);
        o.put("server_time", j.optString("time", ""));
        o.put("summary_state", state);
        o.put("summary_text", text);
        o.put("detail_text", detail);
        o.put("bus_count", count);
        o.put("buses", buses);
        o.put("stops", stops);
        o.put("strip", strip);
        return o;
    }

    private static JSONObject errorRoute(Meta m, String msg) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("key", m.key);
        o.put("code", m.code);
        o.put("short_label", m.shortLabel());
        o.put("title", m.title);
        o.put("color", m.color);
        o.put("summary_state", "error");
        o.put("summary_text", "讀取失敗");
        o.put("detail_text", msg == null ? "" : msg);
        o.put("bus_count", 0);
        o.put("buses", new JSONArray());
        o.put("stops", new JSONArray());
        o.put("strip", new JSONArray());
        return o;
    }

    /**
     * 同時抓 6 個路線方向，存入快取並回傳。
     * 有設定 TDX 金鑰時：台灣好行讀取失敗的路線改用 TDX；並為每台車補上方向、時速、GPS 時間。
     */
    static synchronized JSONObject fetchStatuses(Context c) throws JSONException {
        ExecutorService pool = Executors.newFixedThreadPool(ROUTES.length);
        List<Future<JSONObject>> fs = new ArrayList<>();
        for (Meta m : ROUTES) fs.add(pool.submit(() -> parseStatus(m, fetch(4, m.key))));
        boolean tdx = TdxClient.configured(c);
        JSONArray routes = new JSONArray();
        int total = 0, failed = 0, fromTdx = 0;
        for (int i = 0; i < ROUTES.length; i++) {
            JSONObject r;
            try {
                r = fs.get(i).get();
                r.put("source", "taiwanbus");
            } catch (Exception e) {
                Throwable t = e.getCause() != null ? e.getCause() : e;
                r = null;
                if (tdx) {
                    try {
                        r = parseStatus(ROUTES[i], TdxClient.asTaiwanBus(c, ROUTES[i]));
                        r.put("source", "tdx");
                        fromTdx++;
                    } catch (Exception e2) {
                        t = e2;
                    }
                }
                if (r == null) {
                    failed++;
                    r = errorRoute(ROUTES[i], t.getMessage());
                }
            }
            total += r.optInt("bus_count", 0);
            routes.put(r);
        }
        pool.shutdown();

        boolean enriched = false;
        if (tdx) {
            try {
                Map<String, TdxClient.Pos> pos = TdxClient.positions(c);
                long now = System.currentTimeMillis();
                for (int i = 0; i < routes.length(); i++) {
                    JSONArray buses = routes.getJSONObject(i).optJSONArray("buses");
                    if (buses == null) continue;
                    for (int k = 0; k < buses.length(); k++) {
                        JSONObject b = buses.getJSONObject(k);
                        TdxClient.Pos p = pos.get(b.optString("car"));
                        if (p == null) continue;
                        if (p.heading != null) b.put("heading", p.heading);
                        if (p.speed != null) b.put("speed", p.speed);
                        if (p.gpsTime > 0) {
                            b.put("gps_time", new SimpleDateFormat("HH:mm:ss", Locale.TAIWAN).format(new Date(p.gpsTime)));
                            b.put("gps_age_sec", Math.max(0, (now - p.gpsTime) / 1000));
                        }
                        enriched = true;
                    }
                }
            } catch (Exception ignored) {
                // TDX 暫時讀不到時，只是少了方向與時速，不影響主要資料
            }
        }

        JSONObject out = new JSONObject();
        out.put("updated_at", new SimpleDateFormat("HH:mm:ss", Locale.TAIWAN).format(new Date()));
        out.put("total_buses", total);
        out.put("failed", failed);
        out.put("tdx_enabled", tdx);
        out.put("tdx_enriched", enriched);
        out.put("tdx_fallback_routes", fromTdx);
        out.put("routes", routes);
        if (failed < ROUTES.length) prefs(c).edit().putString("status", out.toString()).apply();
        return out;
    }

    static JSONObject cachedStatuses(Context c) {
        try {
            String s = prefs(c).getString("status", null);
            return s == null ? null : new JSONObject(s);
        } catch (JSONException e) {
            return null;
        }
    }

    // ---------------- 路線軌跡 ----------------

    /** Google Encoded Polyline 解碼 → [[lat,lon],...] */
    static JSONArray decodePolyline(String s) throws JSONException {
        JSONArray pts = new JSONArray();
        int i = 0, lat = 0, lng = 0;
        while (i < s.length()) {
            int[] v = new int[2];
            for (int k = 0; k < 2; k++) {
                int r = 0, sh = 0, b;
                do {
                    if (i >= s.length()) return pts;
                    b = s.charAt(i++) - 63;
                    r |= (b & 31) << sh;
                    sh += 5;
                } while (b >= 32);
                v[k] = (r & 1) != 0 ? ~(r >> 1) : (r >> 1);
            }
            lat += v[0];
            lng += v[1];
            pts.put(new JSONArray().put(lat / 1e5).put(lng / 1e5));
        }
        return pts;
    }

    static synchronized String geometriesJson(Context c) throws JSONException {
        SharedPreferences p = prefs(c);
        String cached = p.getString("geometry", null);
        if (cached != null && System.currentTimeMillis() - p.getLong("geometryAt", 0) < GEOMETRY_TTL) return cached;
        JSONArray routes = new JSONArray();
        for (Meta m : ROUTES) {
            try {
                JSONObject d = fetch(5, m.key).optJSONObject("data");
                if (d == null) continue;
                JSONArray polys = new JSONArray();
                JSONArray line = d.optJSONArray("line");
                if (line != null) for (int i = 0; i < line.length(); i++) {
                    String li = line.getJSONObject(i).optString("li", "");
                    if (!li.isEmpty()) polys.put(decodePolyline(li));
                }
                JSONArray stops = new JSONArray();
                JSONArray st = d.optJSONArray("stop");
                if (st != null) for (int i = 0; i < st.length(); i++) {
                    JSONObject s = st.getJSONObject(i);
                    Double lat = num(s.opt("lat")), lon = num(s.opt("lon"));
                    if (lat == null || lon == null) continue;
                    stops.put(new JSONObject().put("name", s.optString("na")).put("lat", lat).put("lon", lon)
                            .put("addr", s.optString("addr", "")).put("ptime", ""));
                }
                routes.put(new JSONObject().put("key", m.key).put("title", m.title).put("color", m.color)
                        .put("polylines", polys).put("stops", stops));
            } catch (Exception ignored) {
                // 單一路線失敗不影響其他路線
            }
        }
        String out = new JSONObject().put("routes", routes).toString();
        if (routes.length() > 0) p.edit().putString("geometry", out).putLong("geometryAt", System.currentTimeMillis()).apply();
        else if (cached != null) return cached;
        return out;
    }
}
