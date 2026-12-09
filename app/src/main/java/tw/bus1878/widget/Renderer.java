package tw.bus1878.widget;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;

import java.util.List;

/** 把每條路線、每個方向畫成一條「起點 → 終點」進度條，車輛以圓點標示。 */
final class Renderer {
    static final int BG = 0xFF0D1C24;
    private static final int ROW_H = 112;
    private static final int PAD = 18;

    static int colorOf(String route) {
        switch (route) {
            case "1878A": return 0xFF19A7B3;
            case "1878B": return 0xFFF0A020;
            default:      return 0xFFE0268C;
        }
    }

    private static String shortName(String s) {
        if (s == null) return "";
        return s.replace("轉運站", "").replace("(", "（").replace(")", "）");
    }

    private static String fit(Paint p, String s, float max) {
        if (p.measureText(s) <= max) return s;
        int n = p.breakText(s, true, max - p.measureText("…"), null);
        return s.substring(0, Math.max(0, n)) + "…";
    }

    static Bitmap draw(List<Tdx.Row> rows, int w) {
        int h = Math.max(1, rows.size()) * ROW_H + 8;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(BG);

        Paint bold = new Paint(Paint.ANTI_ALIAS_FLAG);
        bold.setTypeface(Typeface.DEFAULT_BOLD);
        bold.setTextSize(30);
        Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        txt.setTextSize(27);
        txt.setColor(Color.WHITE);
        Paint mute = new Paint(Paint.ANTI_ALIAS_FLAG);
        mute.setTextSize(23);
        mute.setColor(0xFF8FA6B0);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStrokeCap(Paint.Cap.ROUND);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);

        if (rows.isEmpty()) {
            cv.drawText("查無路線資料", PAD, 60, txt);
            return bmp;
        }

        int y = 0;
        for (Tdx.Row r : rows) {
            int col = colorOf(r.route);
            float right = w - PAD;

            // 第一行：路線名稱、方向、車輛數
            bold.setColor(col);
            cv.drawText(r.route, PAD, y + 36, bold);
            float x = PAD + bold.measureText(r.route) + 14;
            String count = r.buses.isEmpty() ? "目前無車" : r.buses.size() + " 輛行駛中";
            float cw = mute.measureText(count);
            cv.drawText(count, right - cw, y + 36, mute);
            cv.drawText(fit(txt, "往 " + shortName(r.dest()), right - cw - x - 12), x, y + 36, txt);

            // 第二行：進度條
            float cy = y + 64, x0 = PAD + 8, x1 = right - 8;
            line.setColor((col & 0x00FFFFFF) | 0x55000000);
            line.setStrokeWidth(7);
            cv.drawLine(x0, cy, x1, cy, line);
            int n = r.stops.size();
            dot.setColor((col & 0x00FFFFFF) | 0xBB000000);
            for (int i = 0; i < n; i++) {
                float sx = n > 1 ? x0 + (x1 - x0) * i / (n - 1) : x0;
                cv.drawCircle(sx, cy, 4, dot);
            }
            StringBuilder desc = new StringBuilder();
            for (Tdx.Bus b : r.buses) {
                float pos = position(r, b);
                if (pos >= 0 && n > 1) {
                    float bx = x0 + (x1 - x0) * pos / (n - 1);
                    dot.setColor(Color.WHITE);
                    cv.drawCircle(bx, cy, 14, dot);
                    dot.setColor(col);
                    cv.drawCircle(bx, cy, 10, dot);
                }
                if (desc.length() > 0) desc.append("   ");
                desc.append(b.plate).append(b.arrive ? " 到 " : " 過 ").append(shortName(b.stopName));
            }

            // 第三行：車牌與所在站
            String d = desc.length() > 0 ? desc.toString()
                    : (n > 1 ? shortName(r.stops.get(0).name) + " → " + shortName(r.dest()) : "");
            cv.drawText(fit(mute, d, right - PAD), PAD, y + 102, mute);
            y += ROW_H;
        }
        return bmp;
    }

    /** 車在站序中的位置；已離站的車畫在往下一站的半路上。 */
    private static float position(Tdx.Row r, Tdx.Bus b) {
        int idx = -1;
        for (int i = 0; i < r.stops.size(); i++) {
            if (r.stops.get(i).uid.equals(b.stopUid)) { idx = i; break; }
        }
        if (idx < 0) {
            int best = Integer.MAX_VALUE;
            for (int i = 0; i < r.stops.size(); i++) {
                int dd = Math.abs(r.stops.get(i).seq - b.seq);
                if (dd < best) { best = dd; idx = i; }
            }
        }
        if (idx < 0) return -1;
        float pos = idx;
        if (!b.arrive && idx < r.stops.size() - 1) pos += 0.5f;
        return pos;
    }
}
