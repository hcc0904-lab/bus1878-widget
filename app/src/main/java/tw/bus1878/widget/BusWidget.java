package tw.bus1878.widget;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.RemoteViews;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 主畫面小工具：螢幕亮著時每隔一段時間自動更新，也可按 ↻ 立即更新。 */
public class BusWidget extends AppWidgetProvider {
    static final String ACTION_REFRESH = "tw.bus1878.widget.REFRESH";
    static final int IMG_W = 720;

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        schedule(c);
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
                update(app);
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

    /** RTC（非喚醒）鬧鐘：手機休眠時不會耗電，亮螢幕後會補一次更新。 */
    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long ms = Math.max(60, Tdx.prefs(c).getInt("ivl", 60)) * 1000L;
        am.cancel(refreshIntent(c));
        am.setRepeating(AlarmManager.RTC, System.currentTimeMillis() + ms, ms, refreshIntent(c));
    }

    private static RemoteViews base(Context c) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.setOnClickPendingIntent(R.id.refresh, refreshIntent(c));
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 1, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        v.setOnClickPendingIntent(R.id.title, pi);
        v.setOnClickPendingIntent(R.id.img, pi);
        return v;
    }

    static void update(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        ComponentName cn = new ComponentName(c, BusWidget.class);
        int[] ids = m.getAppWidgetIds(cn);
        if (ids == null || ids.length == 0) return;

        RemoteViews busy = base(c);
        busy.setTextViewText(R.id.time, "更新中…");
        m.partiallyUpdateAppWidget(ids, busy);

        try {
            List<Tdx.Row> rows = Tdx.fetch(c);
            Bitmap bmp = Renderer.draw(rows, IMG_W);
            RemoteViews v = base(c);
            v.setImageViewBitmap(R.id.img, bmp);
            v.setTextViewText(R.id.time,
                    new SimpleDateFormat("HH:mm:ss", Locale.TAIWAN).format(new Date()));
            v.setViewVisibility(R.id.msg, View.GONE);
            m.updateAppWidget(ids, v);
        } catch (Exception e) {
            RemoteViews v = base(c);
            v.setTextViewText(R.id.time, "更新失敗");
            v.setTextViewText(R.id.msg, e.getMessage() == null ? "連線失敗" : e.getMessage());
            v.setViewVisibility(R.id.msg, View.VISIBLE);
            m.partiallyUpdateAppWidget(ids, v);
        }
    }
}
