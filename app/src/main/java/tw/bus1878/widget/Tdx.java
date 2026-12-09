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
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 從交通部 TDX 取得 1878 / 1878A / 1878B 的站序與即時車輛位置。 */
final class Tdx {
    static final String[] ROUTES = {"1878", "1878A", "1878B"};
    private static final String API = "https://tdx.transportdata.tw/api/basic/v2/Bus/";
    private static final String TOKEN_URL =
            "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token";
    private static final long STOPS_TTL = 24L * 3600 * 1000;      // 站序快取一天
    private static final long STALE_MS = 15L * 60 * 1000;          // 超過 15 分鐘沒回報的車不顯示

    static final class Stop {
        String uid, name;
        int seq;
    }

    static final class Bus {
        String plate, stopUid, stopName;
        int seq;
        boolean arrive;
        long time;
    }

    static final class Row {
        String route;
        int dir;
        final List<Stop> stops = new ArrayList<>();
        final List<Bus> buses = new ArrayList<>();

        String dest() {
            if (stops.isEmpty()) return dir == 0 ? "去程" : "返程";
            return stops.get(stops.size() - 1).name;
        }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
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
        String id = p.getString("id", ""), sec = p.getString("sec", "");
        if (id.isEmpty() || sec.isEmpty()) return null;
        if (!force && p.getLong("tokExp", 0) > System.currentTimeMillis() + 60_000) {
            return p.getString("tok", null);
        }
        String body = "grant_type=client_credentials&client_id=" + URLEncoder.encode(id, "UTF-8")
                + "&client_secret=" + URLEncoder.encode(sec, "UTF-8");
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
        if (code != 200) throw new IOException("金鑰驗證失敗（" + code + "），請檢查 Client Id / Secret");
        JSONObject j = new JSONObject(read(h.getInputStream()));
        String t = j.getString("access_token");
        p.edit().putString("tok", t)
                .putLong("tokExp", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000)
                .apply();
        return t;
    }

    private static String routeFilter() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ROUTES.length; i++) {
            if (i > 0) sb.append(" or ");
            sb.append("RouteName/Zh_tw eq '").append(ROUTES[i]).append("'");
        }
        return sb.toString();
    }

    /** useFilter=true：用 OData 篩三條路線；false：用路徑 /1878 再在本機篩。 */
    private static JSONArray get(Context c, String kind, boolean useFilter, boolean retry)
            throws IOException, JSONException {
        String tok = token(c, false);
        String url = useFilter
                ? API + kind + "/InterCity?$format=JSON&$filter="
                    + URLEncoder.encode(routeFilter(), "UTF-8").replace("+", "%20")
                : API + kind + "/InterCity/1878?$format=JSON";
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(15_000);
        h.setRequestProperty("Accept", "application/json");
        if (tok != null) h.setRequestProperty("Authorization", "Bearer " + tok);
        int code = h.getResponseCode();
        if (code == 401 && tok != null && retry) {
            token(c, true);
            return get(c, kind, useFilter, false);
        }
        if (code == 401 || code == 403) {
            throw new IOException(tok == null ? "請先開啟 App 輸入 TDX 金鑰" : "金鑰沒有權限（" + code + "）");
        }
        if (code == 429) throw new IOException("呼叫太頻繁，請把更新間隔調長");
        if (code != 200) throw new IOException("TDX 回應錯誤 " + code);
        JSONArray raw = new JSONArray(read(h.getInputStream()));
        JSONArray out = new JSONArray();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject o = raw.getJSONObject(i);
            if (isOurRoute(name(o.optJSONObject("RouteName")))) out.put(o);
        }
        return out;
    }

    private static boolean isOurRoute(String n) {
        for (String r : ROUTES) if (r.equals(n)) return true;
        return false;
    }

    private static String name(JSONObject o) {
        return o == null ? "" : o.optString("Zh_tw", "").trim();
    }

    private static long parseTime(String s) {
        try {
            return OffsetDateTime.parse(s).toInstant().toEpochMilli();
        } catch (Exception e) {
            return 0;
        }
    }

    // ---------------- 組資料 ----------------

    /** 取得目前所有路線/方向的站序與車輛。 */
    static List<Row> fetch(Context c) throws IOException, JSONException {
        SharedPreferences p = prefs(c);
        boolean useFilter = p.getBoolean("useFilter", true);

        JSONArray sor = null;
        String cached = p.getString("stops", null);
        if (cached != null && System.currentTimeMillis() - p.getLong("stopsAt", 0) < STOPS_TTL) {
            sor = new JSONArray(cached);
        }
        if (sor == null || sor.length() == 0) {
            sor = get(c, "StopOfRoute", true, true);
            useFilter = true;
            if (sor.length() == 0) {            // 篩選語法不被接受時的備援
                sor = get(c, "StopOfRoute", false, true);
                useFilter = false;
            }
            p.edit().putString("stops", sor.toString())
                    .putLong("stopsAt", System.currentTimeMillis())
                    .putBoolean("useFilter", useFilter).apply();
        }

        Map<String, Row> rows = new LinkedHashMap<>();
        for (String r : ROUTES) for (int d = 0; d <= 1; d++) rows.put(r + "|" + d, null);

        for (int i = 0; i < sor.length(); i++) {
            JSONObject o = sor.getJSONObject(i);
            String route = name(o.optJSONObject("RouteName"));
            int dir = o.optInt("Direction", 0);
            JSONArray st = o.optJSONArray("Stops");
            if (st == null) continue;
            String key = route + "|" + dir;
            Row row = rows.get(key);
            if (row != null && row.stops.size() >= st.length()) continue;   // 子路線取站數最多的一條
            row = new Row();
            row.route = route;
            row.dir = dir;
            for (int k = 0; k < st.length(); k++) {
                JSONObject s = st.getJSONObject(k);
                Stop stop = new Stop();
                stop.uid = s.optString("StopUID");
                stop.name = name(s.optJSONObject("StopName"));
                stop.seq = s.optInt("StopSequence", k + 1);
                row.stops.add(stop);
            }
            Collections.sort(row.stops, (a, b) -> Integer.compare(a.seq, b.seq));
            rows.put(key, row);
        }

        JSONArray a2 = get(c, "RealTimeNearStop", useFilter, true);
        Map<String, Bus> latest = new HashMap<>();
        Map<String, String> busKey = new HashMap<>();
        long now = System.currentTimeMillis();
        for (int i = 0; i < a2.length(); i++) {
            JSONObject o = a2.getJSONObject(i);
            long t = parseTime(o.optString("GPSTime", o.optString("UpdateTime", "")));
            if (t == 0 || now - t > STALE_MS) continue;
            String plate = o.optString("PlateNumb", "");
            if (plate.isEmpty() || plate.equals("-1")) continue;
            Bus old = latest.get(plate);
            if (old != null && old.time >= t) continue;
            Bus b = new Bus();
            b.plate = plate;
            b.stopUid = o.optString("StopUID");
            b.stopName = name(o.optJSONObject("StopName"));
            b.seq = o.optInt("StopSequence", 0);
            b.arrive = o.optInt("A2EventType", 0) == 1;
            b.time = t;
            latest.put(plate, b);
            busKey.put(plate, name(o.optJSONObject("RouteName")) + "|" + o.optInt("Direction", 0));
        }
        for (Map.Entry<String, Bus> e : latest.entrySet()) {
            String key = busKey.get(e.getKey());
            Row row = rows.get(key);
            if (row == null) {
                row = new Row();
                String[] parts = key.split("\\|");
                row.route = parts[0];
                row.dir = Integer.parseInt(parts[1]);
                rows.put(key, row);
            }
            row.buses.add(e.getValue());
        }

        List<Row> out = new ArrayList<>();
        for (Row r : rows.values()) if (r != null) out.add(r);
        return out;
    }
}
