# 門市打卡 PDA Android App

這個 repo 維護既有 `tw.spx.pdapunch` Android App。新版沿用相同套件名稱與公司簽章，可原地更新既有 PDA。

## 目前版本內容

- 內建打卡畫面為交接包的 `ui.html` 1.10.2，執行於登入中的 SPX Point WebView。
- 原生橋接只允許門市名單、每日紀錄、畫面更新、連線檢查及打卡；不讀取或複製 Point Cookie。
- 雲端畫面版本經標頭、版本與程式入口檢查；新畫面載入失敗時退回 APK 內建版。
- 門市名單可加密暫存；打卡失敗時加密排入最多 500 筆的待送佇列，恢復連線後補送。
- QR 設定中的 Web App 金鑰、站點與正式 To Pack 會先驗證；敏感設定以 Android Keystore 加密保存。

## 建置與發布

GitHub Actions 的 **Build APK** 手動流程會建置、驗證簽章，並發布 `pda-punch.apk` 與 `SHA256SUMS.txt`。預設 APK 版本為 `1.1.0`；APK 版本與打卡 UI 版本各自管理。

正式簽章需要在 **Settings → Secrets and variables → Actions** 設定：

- `KEYSTORE_B64`：公司正式 `.jks` / `.keystore` 的單行 Base64 內容。
- `KEYSTORE_PASSWORD`：keystore 密碼。
- `KEY_PASSWORD`：只有 key 密碼不同時才需要；未設定時沿用 `KEYSTORE_PASSWORD`。

Alias 沿用既有的 `pda`。Workflow 不會把簽章檔放入 repo 或 Release；也會比對目前最新 Release 的 APK 憑證，避免誤用不同簽章造成 PDA 無法覆蓋安裝。

建置使用 JDK 17、Android Gradle Plugin 9.5.0、Gradle 9.6.0、compile SDK 36；target SDK 暫維持 34，待公司 PDA 實機確認版面與登入後再升級。

## 門市設定

每家門市需由公司受控管理端產生新的 `STORE-PUNCH-V1:` 設定 QR。舊格式 `PDA1|網址|金鑰` 不含新版 Point TO 所需的站點及 To Pack 名稱，請依 [`docs/setting-code.md`](docs/setting-code.md) 產生完整設定。不要把 QR 原文或金鑰放進 GitHub。

## 發布前驗收

請依 [`docs/release-checklist.md`](docs/release-checklist.md) 在公司指定 PDA 確認 Point 登入、QR 設定、畫面、雲端更新、離線補送與簽章覆蓋安裝。按下 Point 打卡會建立真實 TO，測試帳號、門市和時間需由公司指定。
