package tw.bus1878.widget;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 小工具清單：每個路線方向一列。 */
public class WidgetService extends RemoteViewsService {
    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext());
    }

    static final class Factory implements RemoteViewsFactory {
        private final Context c;
        private final List<JSONObject> rows = new ArrayList<>();

        Factory(Context c) { this.c = c; }

        @Override public void onCreate() { }
        @Override public void onDestroy() { rows.clear(); }

        @Override
        public void onDataSetChanged() {
            rows.clear();
            JSONObject s = BusData.cachedStatuses(c);
            if (s == null) return;
            JSONArray r = s.optJSONArray("routes");
            if (r == null) return;
            // 行駛中的排前面，今日未營運的排最後
            List<JSONObject> later = new ArrayList<>();
            for (int i = 0; i < r.length(); i++) {
                JSONObject o = r.optJSONObject(i);
                if (o == null) continue;
                if ("unoperated".equals(o.optString("summary_state"))) later.add(o); else rows.add(o);
            }
            rows.addAll(later);
        }

        @Override public int getCount() { return rows.size(); }

        private static int parseColor(String s, int def) {
            try { return Color.parseColor(s); } catch (Exception e) { return def; }
        }

        @Override
        public RemoteViews getViewAt(int pos) {
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_row);
            if (pos >= rows.size()) return v;
            JSONObject r = rows.get(pos);
            int color = parseColor(r.optString("color"), 0xFF0EA5E9);
            String state = r.optString("summary_state");

            v.setInt(R.id.bar, "setBackgroundColor", color);
            v.setTextViewText(R.id.code, r.optString("code"));
            v.setInt(R.id.code, "setBackgroundColor", color);
            v.setTextViewText(R.id.dir, r.optString("direction", r.optString("short_label")));
            v.setTextViewText(R.id.state, r.optString("summary_text"));
            int stateColor;
            switch (state) {
                case "running":   stateColor = 0xFF86EFAC; break;
                case "scheduled": stateColor = 0xFF7DD3FC; break;
                case "error":     stateColor = 0xFFFCA5A5; break;
                default:          stateColor = 0xFF94A3B8;
            }
            v.setTextColor(R.id.state, stateColor);

            boolean compact = "unoperated".equals(state) || "idle".equals(state);
            JSONArray stops = r.optJSONArray("stops");
            if (compact || stops == null || stops.length() < 2) {
                v.setViewVisibility(R.id.strip, View.GONE);
            } else {
                v.setViewVisibility(R.id.strip, View.VISIBLE);
                v.setImageViewBitmap(R.id.strip, StripRenderer.draw(color, stops.length(), r.optJSONArray("strip")));
                v.setTextViewText(R.id.ends, stops.optJSONObject(0).optString("name").replace("轉運站", "")
                        + " → " + stops.optJSONObject(stops.length() - 1).optString("name").replace("轉運站", ""));
            }
            v.setViewVisibility(R.id.ends, compact || stops == null || stops.length() < 2 ? View.GONE : View.VISIBLE);
            String detail = r.optString("detail_text", "");
            v.setTextViewText(R.id.detail, detail);
            v.setViewVisibility(R.id.detail, detail.isEmpty() ? View.GONE : View.VISIBLE);

            Intent fill = new Intent();
            fill.putExtra(BusWidget.EXTRA_ROUTE, r.optString("key"));
            v.setOnClickFillInIntent(R.id.row, fill);
            return v;
        }

        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int pos) { return pos; }
        @Override public boolean hasStableIds() { return false; }
    }
}
