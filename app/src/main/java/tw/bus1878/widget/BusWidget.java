package tw.bus1878.widget;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONObject;

/**
 * 主畫面小工具。
 * 螢幕亮著時每 60 秒自動更新（RTC 鬧鐘：手機休眠時不會喚醒、不耗電），右上角 ⟳ 可立即更新。
 */
public class BusWidget extends AppWidgetProvider {
    static final String ACTION_REFRESH = "tw.bus1878.widget.REFRESH";
    static final String EXTRA_ROUTE = "route";
    private static final long INTERVAL_MS = 60_000;

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        schedule(c);
        render(c, null);          // 先用快取畫面
        refreshAsync(c);
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        super.onReceive(c, intent);
        if (ACTION_REFRESH.equals(intent.getAction())) refreshAsync(c);
    }

    @Override
    public void onEnabled(Context c) {
        schedule(c);
    }

    @Override
    public void onDisabled(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(refreshIntent(c));
    }

    private void refreshAsync(Context c) {
        final PendingResult pr = goAsync();
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                refreshNow(app);
            } finally {
                pr.finish();
            }
        }).start();
    }

    static PendingIntent refreshIntent(Context c) {
        Intent i = new Intent(c, BusWidget.class).setAction(ACTION_REFRESH);
        return PendingIntent.getBroadcast(c, 0, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        am.cancel(refreshIntent(c));
        am.setRepeating(AlarmManager.RTC, System.currentTimeMillis() + INTERVAL_MS, INTERVAL_MS, refreshIntent(c));
    }

    private static int[] ids(Context c) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, BusWidget.class));
    }

    /** 抓最新資料並更新所有小工具。 */
    static void refreshNow(Context c) {
        int[] ids = ids(c);
        if (ids == null || ids.length == 0) return;
        RemoteViews busy = new RemoteViews(c.getPackageName(), R.layout.widget);
        busy.setTextViewText(R.id.sub, "更新中…");
        AppWidgetManager.getInstance(c).partiallyUpdateAppWidget(ids, busy);
        String err = null;
        try {
            JSONObject s = BusData.fetchStatuses(c);
            if (s.optInt("failed") >= BusData.ROUTES.length) err = "無法連線台灣好行，稍後自動重試";
        } catch (Exception e) {
            err = "更新失敗：" + e.getMessage();
        }
        render(c, err);
    }

    /** 用快取資料重畫（App 內地圖更新後也會呼叫）。 */
    static void render(Context c, String error) {
        int[] ids = ids(c);
        if (ids == null || ids.length == 0) return;
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        JSONObject s = BusData.cachedStatuses(c);

        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        String sub;
        if (error != null) sub = error;
        else if (s == null) sub = "點 ⟳ 取得即時資料";
        else {
            int n = s.optInt("total_buses", 0);
            sub = "更新 " + s.optString("updated_at", "--") + " · " + (n > 0 ? n + " 輛行駛中" : "目前無車行駛");
        }
        v.setTextViewText(R.id.sub, sub);
        v.setTextColor(R.id.sub, error != null ? 0xFFFCA5A5 : 0xFF94A3B8);

        Intent svc = new Intent(c, WidgetService.class);
        svc.setData(Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME)));
        v.setRemoteAdapter(R.id.list, svc);
        v.setEmptyView(R.id.list, R.id.empty);

        v.setOnClickPendingIntent(R.id.refresh, refreshIntent(c));
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.map, PendingIntent.getActivity(c, 1, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        v.setOnClickPendingIntent(R.id.header, PendingIntent.getActivity(c, 2, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        // 點某一列 → 打開地圖並聚焦那條路線（範本 Intent 必須是 MUTABLE 才能填入路線）
        Intent tpl = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(c, 3, tpl,
                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        v.setViewVisibility(R.id.empty, s == null ? View.VISIBLE : View.GONE);

        m.updateAppWidget(ids, v);
        m.notifyAppWidgetViewDataChanged(ids, R.id.list);
    }
}
