# 門市 PDA 發布前檢查

## 建置與簽章

- 確認 package name 維持 `tw.spx.pdapunch`，以便既有安裝原地更新。
- 確認 Release 使用公司保管且可備份的正式 keystore；首次發版後不可遺失或另換金鑰。
- 確認 APK 簽章、SHA-256、版本碼、版本名稱與 GitHub Release 檔名。
- 確認發布帳號、repo owner、repo 可見性及 Android 開發者身分驗證由公司指定人員處理。

## 公司 PDA

- 確認 Android 版本、WebView 版本、螢幕尺寸、直橫向和 MDM 的側載限制。
- 用測試帳號確認 Point 能在 App 內登入；Google OAuth 若拒絕內嵌 WebView，不要繞過政策，應由 IT 確認支援的登入方式。
- 確認登入完成後仍回到 `sp.spx.shopee.tw`，畫面按鈕、九宮格及確認畫面在 PDA 尺寸可用。
- 確認狀態列分別顯示 Point 登入、雲端連線與待補送筆數；切斷網路時雲端顯示「未連接」，恢復後由實際雲端請求更新狀態。
- 確認「待補送 0 筆」不會被當成雲端已連線；在設定選單核對雲端狀態和最近檢查時間。
- 掃描測試設定碼，確認換店設定會清除舊快取；不得在截圖或 log 中留下 QR 內容。
- 測試離線待補送、App 重啟、5 分鐘補送、雲端新 UI 更新、壞版退回和同簽章覆蓋安裝。
- 使用公司指定的測試 To Pack 與門市設定碼；南部門市的站點為 SOC S。

## 真實打卡

- 真正按下「確認打卡」會建立公司 Point TO。測試前由公司指定門市、工號和時段，並確認不會影響正常出勤。
- `SPTTW` 區經理／店長工號的 Point TO 接受情況尚未有實機驗證；主管名單及每日時數報表需另外核對。
- 每日打卡時數判定是依既有公司報表反推，需由營運／人資確認規則後才能當正式考核報表使用。

## 發布與安裝

- GitHub Release 必須附 `pda-punch.apk` 和 `SHA256SUMS.txt`。
- QR Code 指向 `releases/latest/download/pda-punch.apk`，但正式列印前先用 PDA 驗證下載、安裝和覆蓋更新。
- Android 開發者驗證自 2026 年起分區推行；部署區域與公司裝置政策需由管理員確認 package name 和簽章憑證是否需要登記。
