# 門市打卡 PDA Android App

這個 repo 維護既有 `tw.spx.pdapunch` Android App。新版沿用相同套件名稱與公司簽章，可原地更新既有 PDA。

## 雙入口、同一套打卡

- 電腦入口：Chrome Point 擴充功能。
- PDA 入口：Android App 在自己的 WebView 登入 Point，再顯示同一套打卡畫面。
- 唯一畫面來源是 `shared/ui.html`；Apps Script 部署成 `ui.html`，Android APK 直接把 `shared/` 納入 assets。
- 兩邊都呼叫主 Apps Script 的 `list`、`day`、`ui`、`punch`，使用同一個 `STORE_KEY`，建立 Point TO 並寫回同一份打卡紀錄和每日工時計算。
- 舊的 `PDA1`／`PDA_KEY` 獨立 PDA 服務不屬於這條流程；歷史 PDA 分頁保留查閱，不再作為新 APK 的後端。

## 目前版本內容

- 共用打卡畫面為 `shared/ui.html` 1.10.3，執行於登入中的 SPX Point WebView。
- 原生橋接只允許門市名單、每日紀錄、畫面更新、連線檢查及打卡；不讀取或複製 Point Cookie。
- PDA 分開顯示 Point 登入狀態、雲端 Apps Script 連線狀態與待補送筆數；待補送為 0 只代表沒有排隊紀錄，不代表雲端已連線。
- 雲端畫面版本經標頭、版本與程式入口檢查；新畫面載入失敗時退回 APK 內建版。
- 門市名單可加密暫存；打卡失敗時加密排入最多 500 筆的待送佇列，恢復連線後補送。
- QR 設定中的 Web App 金鑰、站點與正式 To Pack 會先驗證；敏感設定以 Android Keystore 加密保存。

## 建置與發布

GitHub Actions 的 **Build APK** 手動流程會建置、驗證簽章，並發布 `pda-punch.apk` 與 `SHA256SUMS.txt`。下一版 APK 預設為 `1.1.2`；APK 版本與打卡 UI 版本各自管理。

正式簽章需要在 **Settings → Secrets and variables → Actions** 設定：

- `KEYSTORE_B64`：公司正式 `.jks` / `.keystore` 的單行 Base64 內容。
- `KEYSTORE_PASSWORD`：keystore 密碼。
- `KEY_PASSWORD`：只有 key 密碼不同時才需要；未設定時沿用 `KEYSTORE_PASSWORD`。

Alias 沿用既有的 `pda`。Workflow 不會把簽章檔放入 repo 或 Release；也會比對目前最新 Release 的 APK 憑證，避免誤用不同簽章造成 PDA 無法覆蓋安裝。

建置使用 JDK 17、Android Gradle Plugin 9.5.0、Gradle 9.6.0、compile SDK 36；target SDK 暫維持 34，待公司 PDA 實機確認版面與登入後再升級。

## 門市設定

由主 Apps Script 加入 [`apps-script/PointPdaSetupCode.gs`](apps-script/PointPdaSetupCode.gs)，並在 `onOpen()` 加入選單項目後產生 `STORE-PUNCH-V1:` 設定 QR。它使用主系統 `STORE_KEY`、`預設站點` 和 `PDA Point To Pack 名稱`。To Pack 名稱目前預設為「門市打卡用_測試」。舊格式 `PDA1|網址|金鑰` 不含新版 Point TO 所需欄位，不能給此 APK 使用。不要把 QR 原文或金鑰放進 GitHub。

## 發布前驗收

請依 [`docs/release-checklist.md`](docs/release-checklist.md) 在公司指定 PDA 確認 Point 登入、QR 設定、畫面、雲端更新、離線補送與簽章覆蓋安裝。按下 Point 打卡會建立真實 TO，測試帳號、門市和時間需由公司指定。
