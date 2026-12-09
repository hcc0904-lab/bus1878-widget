package tw.bus1878.widget;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** 設定 TDX 金鑰與更新間隔，並預覽小工具畫面。 */
public class MainActivity extends Activity {
    private EditText id, sec, ivl;
    private TextView status;
    private ImageView preview;

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private EditText field(LinearLayout box, String label, int type) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(14);
        t.setPadding(0, dp(14), 0, dp(4));
        box.addView(t);
        EditText e = new EditText(this);
        e.setInputType(type);
        e.setSingleLine(true);
        box.addView(e, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        return e;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("1878 即時小工具");
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(32));
        sv.addView(box);

        TextView intro = new TextView(this);
        intro.setTextSize(15);
        intro.setText("顯示 1878、1878A、1878B 兩個方向的即時車輛位置。\n\n"
                + "1. 到 https://tdx.transportdata.tw 免費註冊，於「會員中心 → API 金鑰」取得 Client Id 與 Client Secret。\n"
                + "2. 填入下方並按「儲存並測試」。\n"
                + "3. 回到主畫面，長按空白處 → 小工具 → 找「1878 即時小工具」拖到主畫面。");
        Linkify.addLinks(intro, Linkify.WEB_URLS);
        intro.setMovementMethod(LinkMovementMethod.getInstance());
        box.addView(intro);

        id = field(box, "Client Id", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        sec = field(box, "Client Secret", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ivl = field(box, "自動更新間隔（秒，最少 60）", InputType.TYPE_CLASS_NUMBER);

        SharedPreferences p = Tdx.prefs(this);
        id.setText(p.getString("id", ""));
        sec.setText(p.getString("sec", ""));
        ivl.setText(String.valueOf(p.getInt("ivl", 60)));

        Button save = new Button(this);
        save.setText("儲存並測試");
        save.setOnClickListener(v -> save());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        box.addView(save, lp);

        status = new TextView(this);
        status.setTextSize(14);
        status.setPadding(0, dp(12), 0, dp(12));
        box.addView(status);

        preview = new ImageView(this);
        preview.setAdjustViewBounds(true);
        box.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(sv);
        if (!p.getString("id", "").isEmpty()) test();
    }

    private void save() {
        int s;
        try {
            s = Integer.parseInt(ivl.getText().toString().trim());
        } catch (NumberFormatException e) {
            s = 60;
        }
        s = Math.max(60, Math.min(1800, s));
        ivl.setText(String.valueOf(s));
        Tdx.prefs(this).edit()
                .putString("id", id.getText().toString().trim())
                .putString("sec", sec.getText().toString().trim())
                .putInt("ivl", s)
                .remove("tok").remove("tokExp")
                .apply();
        BusWidget.schedule(this);
        test();
    }

    private void test() {
        status.setText("連線中…");
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            try {
                List<Tdx.Row> rows = Tdx.fetch(app);
                final Bitmap bmp = Renderer.draw(rows, BusWidget.IMG_W);
                int buses = 0;
                for (Tdx.Row r : rows) buses += r.buses.size();
                final String msg = "連線成功：" + rows.size() + " 個路線方向，目前 " + buses + " 輛車在路上。下方為小工具預覽。";
                runOnUiThread(() -> {
                    status.setText(msg);
                    preview.setImageBitmap(bmp);
                });
                sendBroadcast(new Intent(app, BusWidget.class).setAction(BusWidget.ACTION_REFRESH));
            } catch (Exception e) {
                final String err = "失敗：" + e.getMessage();
                runOnUiThread(() -> status.setText(err));
            }
        }).start();
    }
}
