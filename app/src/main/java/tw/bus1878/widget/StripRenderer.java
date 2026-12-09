package tw.bus1878.widget;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import org.json.JSONArray;

/** 小工具每一列底下的「起點 → 終點」路線條，圓點是車子。 */
final class StripRenderer {
    static final int W = 600, H = 34;

    static Bitmap draw(int color, int stopCount, JSONArray positions) {
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        float cy = H / 2f, x0 = 14, x1 = W - 14;
        int n = Math.max(stopCount, 2);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(6);
        p.setColor((color & 0x00FFFFFF) | 0x55000000);
        cv.drawLine(x0, cy, x1, cy, p);

        p.setColor((color & 0x00FFFFFF) | 0xCC000000);
        for (int i = 0; i < n; i++) {
            float x = x0 + (x1 - x0) * i / (n - 1);
            cv.drawCircle(x, cy, (i == 0 || i == n - 1) ? 6 : 4, p);
        }

        if (positions != null) {
            for (int i = 0; i < positions.length(); i++) {
                double pos = positions.optDouble(i, -1);
                if (pos < 0) continue;
                float x = (float) (x0 + (x1 - x0) * Math.min(pos, n - 1) / (n - 1));
                p.setColor(Color.WHITE);
                cv.drawCircle(x, cy, 13, p);
                p.setColor(color);
                cv.drawCircle(x, cy, 9.5f, p);
            }
        }
        return bmp;
    }
}
