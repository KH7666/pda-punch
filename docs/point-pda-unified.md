# Point 擴充與 PDA 共用打卡

Point Chrome 擴充與 Android PDA App 是兩個入口，共用 `shared/ui.html` 與主 Apps Script 的 `list`、`day`、`ui`、`punch` API。兩邊都用同一份員工名冊、門市設定、`STORE_KEY`、Point TO 單與「打卡紀錄」，因此可分開使用，也會進到同一套工時邏輯。

## PDA 設定碼

在主 Apps Script 執行「顯示 PDA App 設定碼（Point）」，掃描畫面上的 QR。這是新版 `STORE-PUNCH-V1` 格式，會帶入 Web App `/exec` 網址、`STORE_KEY`、預設站點和 PDA Point To Pack 名稱。To Pack 名稱預設為 `門市打卡用_測試`，可在「設定」分頁調整。

舊版 `PDA1|...` 是另一套獨立 PDA API，不能給新版 App 掃描。部署整合版前，先將 PDA 更新到新版 APK；舊版 PDA 打卡 API 移除後，舊 APK 將無法打卡。既有 `PDA*` 分頁保留作歷史資料，不再作為新打卡資料來源。

## 狀態與登入

- Point 登入狀態由 WebView 內目前的 Point API 請求判斷；Point Cookie 留在 WebView 管理，App 不讀取或另存 Cookie。
- 雲端狀態由 PDA 對已設定的 Apps Script 網頁應用程式發出 `ui` 查詢確認，畫面顯示「已連線」、「未連接」或「回應異常」。Point 登入成功不代表 Apps Script 雲端也連線成功。
- 待補送筆數獨立顯示；0 筆只代表目前沒有離線打卡排隊，不能當作雲端連線證明。

## 部署設定

使用 `unified-deploy/appsscript.json` 的 Web App 設定：以部署者身分執行，並允許未登入存取。此設定已獲使用者同意；上傳後仍須在 Apps Script「部署 → 管理部署作業」編輯網頁應用程式部署，選擇新版並部署，才會套用。部署完成後產生新版 PDA 設定碼並掃描。
