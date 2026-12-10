package tw.bus1878.widget;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 交通部 TDX（國道客運 InterCity）：
 * 1. 補上車頭方向、時速、GPS 回報時間（A1 定時定位）
 * 2. 台灣好行讀取失敗時的備援資料來源
 */
final class TdxClient {
    private static final String API = "https://tdx.transportdata.tw/api/basic/v2/Bus/";
    private static final String TOKEN_URL =
            "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token";
    private static final String[] NAMES = {"1878", "1878A", "1878B"};
    private static final long LIVE_TTL = 15_000;               // 即時資料快取 15 秒，避免地圖與小工具重複呼叫
    private static final long STOPS_TTL = 24L * 3600 * 1000;

    private static JSONArray a1Cache, etaCache;
    private static long a1At, etaAt;

    static final class Pos {
        String plate, route;
        int dir;
        double lat, lon;
        Double heading, speed;
        long gpsTime;
    }

    // ---------------- 金鑰 ----------------

    private static SharedPreferences prefs(Context c) { return BusData.prefs(c); }

    static boolean configured(Context c) {
        SharedPreferences p = prefs(c);
        return !p.getString("tdxId", "").isEmpty() && !p.getString("tdxSec", "").isEmpty();
    }

    static String maskedId(Context c) {
        String id = prefs(c).getString("tdxId", "");
        if (id.length() <= 8) return id;
        return id.substring(0, 4) + "…" + id.substring(id.length() - 4);
    }

    static void saveKey(Context c, String id, String sec) {
        prefs(c).edit().putString("tdxId", id == null ? "" : id.trim())
                .putString("tdxSec", sec == null ? "" : sec.trim())
                .remove("tdxTok").remove("tdxTokExp").remove("tdxStops").apply();
        synchronized (TdxClient.class) { a1Cache = null; etaCache = null; }
    }

    // ---------------- 網路 ----------------

    private static String read(InputStream in) throws IOException {
        try (InputStream is = in) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        }
    }

    private static String token(Context c, boolean force) throws IOException, JSONException {
        SharedPreferences p = prefs(c);
        if (!force && p.getLong("tdxTokExp", 0) > System.currentTimeMillis() + 60_000) {
            return p.getString("tdxTok", null);
        }
        String body = "grant_type=client_credentials&client_id=" + URLEncoder.encode(p.getString("tdxId", ""), "UTF-8")
                + "&client_secret=" + URLEncoder.encode(p.getString("tdxSec", ""), "UTF-8");
        HttpURLConnection h = (HttpURLConnection) new URL(TOKEN_URL).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(10_000);
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream o = h.getOutputStream()) {
            o.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = h.getResponseCode();
        if (code != 200) throw new IOException("TDX 金鑰驗證失敗（" + code + "），請檢查 Client Id / Secret");
        JSONObject j = new JSONObject(read(h.getInputStream()));
        String t = j.getString("access_token");
        p.edit().putString("tdxTok", t)
                .putLong("tdxTokExp", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000).apply();
        return t;
    }

    private static JSONArray get(Context c, String kind, boolean retry) throws IOException, JSONException {
        StringBuilder f = new StringBuilder();
        for (int i = 0; i < NAMES.length; i++) {
            if (i > 0) f.append(" or ");
            f.append("RouteName/Zh_tw eq '").append(NAMES[i]).append("'");
        }
        String url = API + kind + "/InterCity?$format=JSON&$filter="
                + URLEncoder.encode(f.toString(), "UTF-8").replace("+", "%20");
        String tok = token(c, false);
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(15_000);
        h.setRequestProperty("Accept", "application/json");
        h.setRequestProperty("Authorization", "Bearer " + tok);
        int code = h.getResponseCode();
        if (code == 401 && retry) {
            token(c, true);
            return get(c, kind, false);
        }
        if (code == 429) throw new IOException("TDX 呼叫太頻繁");
        if (code != 200) throw new IOException("TDX 回應錯誤 " + code);
        return new JSONArray(read(h.getInputStream()));
    }

    private static String name(JSONObject o) {
        return o == null ? "" : o.optString("Zh_tw", "").trim();
    }

    private static long parseTime(String s) {
        try { return OffsetDateTime.parse(s).toInstant().toEpochMilli(); } catch (Exception e) { return 0; }
    }

    /** TDX 路線名稱 + 方向 → 台灣好行的 key（假設 Direction 0 = 去程 = 往宜蘭）。 */
    static String keyOf(String route, int dir) {
        if (dir != 0 && dir != 1) return null;
        return route + ("1878".equals(route) ? "0" : "") + (dir + 1);
    }

    private static synchronized JSONArray a1(Context c) throws IOException, JSONException {
        if (a1Cache == null || System.currentTimeMillis() - a1At > LIVE_TTL) {
            a1Cache = get(c, "RealTimeByFrequency", true);
            a1At = System.currentTimeMillis();
        }
        return a1Cache;
    }

    private static synchronized JSONArray eta(Context c) throws IOException, JSONException {
        if (etaCache == null || System.currentTimeMillis() - etaAt > LIVE_TTL) {
            etaCache = get(c, "EstimatedTimeOfArrival", true);
            etaAt = System.currentTimeMillis();
        }
        return etaCache;
    }

    private static synchronized JSONArray stopsOfRoute(Context c) throws IOException, JSONException {
        SharedPreferences p = prefs(c);
        String s = p.getString("tdxStops", null);
        if (s != null && System.currentTimeMillis() - p.getLong("tdxStopsAt", 0) < STOPS_TTL) return new JSONArray(s);
        JSONArray a = get(c, "StopOfRoute", true);
        p.edit().putString("tdxStops", a.toString()).putLong("tdxStopsAt", System.currentTimeMillis()).apply();
        return a;
    }

    // ---------------- 對外功能 ----------------

    /** 每台車（以車牌為 key）的最新 GPS、方向、時速。 */
    static Map<String, Pos> positions(Context c) throws IOException, JSONException {
        JSONArray a = a1(c);
        Map<String, Pos> out = new HashMap<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            JSONObject bp = o.optJSONObject("BusPosition");
            String plate = o.optString("PlateNumb", "").trim();
            if (bp == null || plate.isEmpty() || plate.equals("-1")) continue;
            Pos p = new Pos();
            p.plate = plate;
            p.route = name(o.optJSONObject("RouteName"));
            p.dir = o.optInt("Direction", 0);
            p.lat = bp.optDouble("PositionLat", 0);
            p.lon = bp.optDouble("PositionLon", 0);
            if (p.lat == 0 || p.lon == 0) continue;
            p.heading = o.has("Azimuth") ? o.optDouble("Azimuth") : null;
            p.speed = o.has("Speed") ? o.optDouble("Speed") : null;
            p.gpsTime = parseTime(o.optString("GPSTime", o.optString("UpdateTime", "")));
            Pos old = out.get(plate);
            if (old == null || old.gpsTime < p.gpsTime) out.put(plate, p);
        }
        return out;
    }

    private static String ptimeOf(JSONObject e, boolean first) {
        if (e == null) return "";
        if (e.has("EstimateTime") && !e.isNull("EstimateTime")) {
            int s = e.optInt("EstimateTime", 0);
            if (s <= 60) return "進站中";
            if (s < 180) return "即將進站";
            return Math.round(s / 60.0) + "分";
        }
        switch (e.optInt("StopStatus", 0)) {
            case 2: return "不停靠";
            case 3: return "末班已過";
            case 4: return "今日未營運";
            default:
                long t = parseTime(e.optString("NextBusTime", ""));
                if (t == 0) return "";
                return new SimpleDateFormat("HH:mm", Locale.TAIWAN).format(new Date(t)) + (first ? "發車" : "");
        }
    }

    /**
     * 台灣好行讀不到時，把 TDX 資料轉成台灣好行的格式，再交給同一套解析程式，
     * 所以地圖與小工具看到的欄位完全一樣。
     */
    static JSONObject asTaiwanBus(Context c, BusData.Meta m) throws IOException, JSONException {
        JSONArray sor = stopsOfRoute(c), etas = eta(c), cars = a1(c);
        List<JSONObject> stops = new ArrayList<>();
        for (int i = 0; i < sor.length(); i++) {
            JSONObject r = sor.getJSONObject(i);
            if (!m.key.equals(keyOf(name(r.optJSONObject("RouteName")), r.optInt("Direction", -1)))) continue;
            JSONArray st = r.optJSONArray("Stops");
            if (st != null && st.length() > stops.size()) {
                stops.clear();
                for (int k = 0; k < st.length(); k++) stops.add(st.getJSONObject(k));
            }
        }
        Collections.sort(stops, (a, b) -> Integer.compare(a.optInt("StopSequence"), b.optInt("StopSequence")));
        if (stops.isEmpty()) throw new IOException("TDX 查無 " + m.shortLabel() + " 站序");

        Map<String, JSONObject> etaByStop = new HashMap<>();
        for (int i = 0; i < etas.length(); i++) {
            JSONObject e = etas.getJSONObject(i);
            if (!m.key.equals(keyOf(name(e.optJSONObject("RouteName")), e.optInt("Direction", -1)))) continue;
            String uid = e.optString("StopUID");
            JSONObject old = etaByStop.get(uid);
            boolean hasEta = e.has("EstimateTime") && !e.isNull("EstimateTime");
            if (old == null || (hasEta && (!old.has("EstimateTime") || old.isNull("EstimateTime")
                    || e.optInt("EstimateTime") < old.optInt("EstimateTime")))) etaByStop.put(uid, e);
        }

        JSONArray data = new JSONArray();
        for (int i = 0; i < stops.size(); i++) {
            JSONObject s = stops.get(i);
            JSONObject e = etaByStop.get(s.optString("StopUID"));
            JSONObject pos = s.optJSONObject("StopPosition");
            JSONObject d = new JSONObject();
            d.put("na", name(s.optJSONObject("StopName")));
            d.put("sequence", String.valueOf(i + 1));
            d.put("ptime", ptimeOf(e, i == 0));
            String plate = e == null ? "" : e.optString("PlateNumb", "").trim();
            boolean moving = e != null && e.has("EstimateTime") && !e.isNull("EstimateTime");
            d.put("car", moving && !plate.equals("-1") ? plate : "");
            d.put("obu_id", "");
            d.put("sid", s.optString("StopUID"));
            if (pos != null) {
                d.put("lat", pos.optDouble("PositionLat", 0));
                d.put("lon", pos.optDouble("PositionLon", 0));
            }
            data.put(d);
        }

        JSONArray carArr = new JSONArray();
        for (int i = 0; i < cars.length(); i++) {
            JSONObject o = cars.getJSONObject(i);
            if (!m.key.equals(keyOf(name(o.optJSONObject("RouteName")), o.optInt("Direction", -1)))) continue;
            JSONObject bp = o.optJSONObject("BusPosition");
            if (bp == null) continue;
            if (System.currentTimeMillis() - parseTime(o.optString("GPSTime", "")) > 15L * 60 * 1000) continue;
            carArr.put(new JSONObject().put("car", o.optString("PlateNumb"))
                    .put("lat", bp.optDouble("PositionLat", 0)).put("lon", bp.optDouble("PositionLon", 0))
                    .put("f", false));
        }
        return new JSONObject().put("data", data).put("stop", new JSONArray()).put("cars", carArr)
                .put("time", new SimpleDateFormat("HH:mm:ss", Locale.TAIWAN).format(new Date()));
    }

    /** 測試金鑰，回傳給設定畫面顯示的訊息。 */
    static JSONObject test(Context c) {
        JSONObject r = new JSONObject();
        try {
            token(c, true);
            synchronized (TdxClient.class) { a1Cache = null; }
            Map<String, Pos> p = positions(c);
            r.put("ok", true);
            r.put("msg", "連線成功：TDX 目前有 " + p.size() + " 輛 1878 系列客運的定位資料。");
        } catch (Exception e) {
            try {
                r.put("ok", false);
                r.put("msg", "連線失敗：" + e.getMessage());
            } catch (JSONException ignored) { }
        }
        return r;
    }
}
