# 1878 / 1878A / 1878B 即時動態 — Android 主畫面小工具

在主畫面直接看到三條路線、兩個方向的車輛位置：每條路線畫成「起點 → 終點」的進度條，圓點就是車，下方列出車牌與所在站。

資料來源：交通部 TDX 運輸資料流通服務（國道客運 StopOfRoute、RealTimeNearStop）。

## 一、取得 APK（不用安裝 Android Studio）

1. 登入 GitHub → 右上角「+」→ **New repository**，名稱例如 `bus1878-widget`，按 Create。
2. 在新 repo 頁面點 **uploading an existing file**，把這個資料夾**解壓縮後的全部內容**（包含 `.github` 資料夾）拖進去，按 **Commit changes**。
   - 如果拖拉時 `.github` 資料夾沒上傳到，可以在 repo 裡按 Add file → Create new file，檔名輸入 `.github/workflows/build-apk.yml`，貼上同名檔案的內容。
3. 上傳後會自動開始編譯（約 3–5 分鐘），可在 **Actions** 分頁看進度。
4. 完成後到 repo 右側 **Releases → latest**，用手機下載 `1878-widget.apk`。

## 二、安裝與設定

1. 手機打開 APK，若出現「禁止安裝未知應用程式」，依提示允許瀏覽器/檔案管理員安裝。
2. 到 <https://tdx.transportdata.tw> 免費註冊會員，在「會員中心 → API 金鑰」取得 **Client Id** 與 **Client Secret**。
3. 打開「1878 即時小工具」App，填入金鑰，按「儲存並測試」，下方會出現小工具預覽。
4. 回主畫面 → 長按空白處 → 小工具 → 找「1878 即時小工具」拖到主畫面（建議 4×3，可調大小）。

## 使用

- 右上角 **↻**：立即更新。
- 自動更新：預設每 60 秒（Android 系統的最短間隔），**只在螢幕亮著時**更新，不會在口袋裡耗電。
- 點小工具標題或圖：打開 App（可改金鑰、更新間隔，看大圖預覽）。
- 「到」= 已到達該站，「過」= 已駛離該站、往下一站中。
- 超過 15 分鐘沒回報位置的車不顯示。

## 檔案結構

```
app/src/main/java/tw/bus1878/widget/
  Tdx.java          取得 TDX 資料（站序快取一天、車輛即時）
  Renderer.java     畫出路線進度條
  BusWidget.java    小工具本體與定時更新
  MainActivity.java 設定畫面
.github/workflows/build-apk.yml  GitHub 雲端自動編譯
```

要增減路線，改 `Tdx.java` 的 `ROUTES` 與 `Renderer.java` 的 `colorOf` 即可。
