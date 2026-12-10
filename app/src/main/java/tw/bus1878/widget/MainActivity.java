package tw.bus1878.widget;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 全路線即時地圖（WebView + assets/map.html），資料由原生程式抓取後傳給網頁。 */
public class MainActivity extends Activity {
    private static final int REQ_LOCATION = 7;
    private WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private String geoOrigin;
    private GeolocationPermissions.Callback geoCallback;

    private static String safeRoute(Intent i) {
        String r = i == null ? null : i.getStringExtra(BusWidget.EXTRA_ROUTE);
        return r != null && r.matches("[A-Za-z0-9]{1,12}") ? r : null;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.parseColor("#0F172A"));
        getWindow().setNavigationBarColor(Color.parseColor("#0F172A"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0B1120"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setGeolocationEnabled(true);
        web.addJavascriptInterface(new Bridge(getApplicationContext()), "AndroidBusBridge");
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    cb.invoke(origin, true, false);
                } else {
                    geoOrigin = origin;
                    geoCallback = cb;
                    requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
                }
            }
        });
        setContentView(web);

        String route = safeRoute(getIntent());
        web.loadUrl("file:///android_asset/map.html" + (route != null ? "?route=" + route : ""));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String route = safeRoute(intent);
        if (route != null && web != null) {
            web.evaluateJavascript("window.focusRouteFromAndroid && window.focusRouteFromAndroid('" + route + "')", null);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_LOCATION || geoCallback == null) return;
        boolean ok = false;
        for (int r : results) if (r == PackageManager.PERMISSION_GRANTED) ok = true;
        geoCallback.invoke(geoOrigin, ok, false);
        geoCallback = null;
    }

    @Override protected void onResume() { super.onResume(); if (web != null) web.onResume(); }
    @Override protected void onPause() { if (web != null) web.onPause(); super.onPause(); }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        if (web != null) {
            web.removeJavascriptInterface("AndroidBusBridge");
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    private void sendToPage(String fn, String json) {
        ui.post(() -> {
            if (web != null) web.evaluateJavascript("window." + fn + "(" + JSONObject.quote(json) + ")", null);
        });
    }

    /** 給 map.html 呼叫的介面。 */
    final class Bridge {
        private final Context app;

        Bridge(Context app) { this.app = app; }

        @JavascriptInterface
        public void requestGeometries() {
            io.execute(() -> {
                String out;
                try {
                    out = BusData.geometriesJson(app);
                } catch (Exception e) {
                    out = "{\"routes\":[]}";
                }
                sendToPage("onAndroidGeometries", out);
            });
        }

        /** 設定面板用：目前 TDX 金鑰狀態（不回傳 Secret）。 */
        @JavascriptInterface
        public String getTdxConfig() {
            try {
                return new JSONObject().put("configured", TdxClient.configured(app))
                        .put("id", TdxClient.maskedId(app)).toString();
            } catch (Exception e) {
                return "{\"configured\":false}";
            }
        }

        @JavascriptInterface
        public void saveTdxKey(String id, String secret) {
            io.execute(() -> {
                TdxClient.saveKey(app, id, secret);
                String msg;
                if (!TdxClient.configured(app)) {
                    msg = "{\"ok\":true,\"msg\":\"已清除 TDX 金鑰，只使用台灣好行資料。\"}";
                } else {
                    msg = TdxClient.test(app).toString();
                }
                sendToPage("onTdxTest", msg);
            });
        }

        @JavascriptInterface
        public void requestStatuses() {
            io.execute(() -> {
                String out;
                try {
                    out = BusData.fetchStatuses(app).toString();
                    BusWidget.render(app, null);       // 順便更新主畫面小工具
                } catch (Exception e) {
                    JSONObject c = BusData.cachedStatuses(app);
                    out = c != null ? c.toString() : "{\"routes\":[],\"total_buses\":0,\"updated_at\":\"--\"}";
                }
                sendToPage("onAndroidStatuses", out);
            });
        }
    }
}
