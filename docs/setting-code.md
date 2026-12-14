# 門市設定碼格式

設定碼由主 Apps Script 的管理選單產生。新版直接在 Point 建立 TO；舊版 `PDA1|網址|金鑰` 使用另一套 API，沒有新版 Point TO 的站點與 To Pack 設定，不能沿用。QR 文字採用：

```text
STORE-PUNCH-V1:<base64url-encoded-utf8-json>
```

解碼後 JSON 欄位：

| 欄位 | 必要 | 說明 |
|---|---|---|
| `app` | 是 | 固定 `tw.spx.pdapunch` |
| `version` | 是 | 固定整數 `1` |
| `webAppUrl` | 是 | Apps Script `/macros/s/<deployment>/exec` HTTPS 網址；只儲存於加密設定，不交給打卡頁面 |
| `storeKey` | 是 | 門市端金鑰；只儲存於加密設定，不交給打卡頁面 |
| `station` | 是 | `SOC N` 或 `SOC S`，必須依門市明確設定 |
| `toPackName` | 是 | Point 中可用的正式 To Pack 名稱；App 不會再用測試名稱代填 |
| `toPackId` | 否 | 選填 To Pack ID |
| `dupMinutes` | 否 | 重複打卡提示分鐘，預設 10 |
| `successSeconds` | 否 | 成功畫面秒數，0 表示按完成才關，預設 30 |
| `autoOpen` | 否 | 是否在 Point 首頁自動展開，預設 false |

App 只接受 HTTPS `script.google.com/macros/s/<deployment>/exec`，拒絕其他網域、query、fragment 和 userinfo。設定資料只以 Android Keystore 加密保存，不會交給打卡頁面；GitHub Secrets 僅保存 APK 簽章材料。請勿把 QR 原文、解碼 JSON、金鑰或部署網址貼到程式碼、Issue、PR、截圖或公開群組。

QR 由 [`apps-script/PointPdaSetupCode.gs`](../apps-script/PointPdaSetupCode.gs) 產生，使用主系統的 `STORE_KEY`，並讀取 `設定` 分頁的預設站點、重複打卡間隔、成功畫面秒數及 To Pack 名稱。
