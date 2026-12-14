/**
 * Setup QR for the Android PDA app that runs the shared Point punch UI.
 * Add the menu entry in the main Code.gs onOpen() function.
 * Uses the existing STORE_KEY and main Web App; never uses the legacy PDA_KEY.
 */
function showPdaPointSetupCode() {
  var settings = readSettings_();
  var properties = PropertiesService.getScriptProperties();
  var url = String(ScriptApp.getService().getUrl() || '').trim();
  var key = String(properties.getProperty('STORE_KEY') || '').trim();
  var station = String(settings['預設站點'] || 'SOC N').trim().toUpperCase();
  var toPackName = String(settings['PDA Point To Pack 名稱'] || '').trim();
  if (!toPackName) {
    toPackName = '門市打卡用_測試';
    setSetting_('PDA Point To Pack 名稱', toPackName);
  }

  if (!/^https:\/\/script\.google\.com\/macros\/s\/[A-Za-z0-9_-]+\/exec$/.test(url)) {
    throw new Error('請先確認目前的 Web App 部署網址以 /exec 結尾。');
  }
  if (key.length < 8 || /[\r\n]/.test(key)) {
    throw new Error('找不到 STORE_KEY；請先在主打卡系統初始化金鑰。');
  }
  if (station !== 'SOC N' && station !== 'SOC S') {
    throw new Error('「設定」分頁的「預設站點」只能是 SOC N 或 SOC S。');
  }
  if (!toPackName || toPackName.length > 80) {
    throw new Error('請在「設定」分頁填入有效的「PDA Point To Pack 名稱」。');
  }

  var dupMinutes = Number(settings['重複打卡間隔（分）']);
  if (!isFinite(dupMinutes)) dupMinutes = 5;
  var successSeconds = Number(settings['成功畫面秒數']);
  if (!isFinite(successSeconds)) successSeconds = 20;

  var config = {
    app: 'tw.spx.pdapunch',
    version: 1,
    webAppUrl: url,
    storeKey: key,
    station: station,
    toPackName: toPackName,
    dupMinutes: dupMinutes,
    successSeconds: successSeconds,
    autoOpen: false
  };
  var encoded = Utilities.base64EncodeWebSafe(JSON.stringify(config), Utilities.Charset.UTF_8).replace(/=+$/, '');
  var code = 'STORE-PUNCH-V1:' + encoded;
  var escapeHtml = function (value) {
    return String(value).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  };
  var html = '<div style="font:14px/1.6 sans-serif;text-align:center">' +
    '<p>給新版 Point PDA App 使用。掃描後會加密保存在這台裝置。</p>' +
    '<div id="q" style="display:inline-block;padding:12px;background:#fff"></div>' +
    '<p>門市站點：' + escapeHtml(station) + '<br>To Pack：' + escapeHtml(toPackName) + '</p>' +
    '<p>掃不到時，把下方設定碼貼進 PDA 的輸入框。</p>' +
    '<textarea readonly style="width:100%;height:82px;font:11px monospace" onclick="this.select()">' + escapeHtml(code) + '</textarea>' +
    '<p style="color:#666;font-size:12px">設定碼包含門市金鑰，只提供給授權的 PDA，不要貼到公開群組。</p>' +
    '<script src="https://cdnjs.cloudflare.com/ajax/libs/qrcodejs/1.0.0/qrcode.min.js"></script>' +
    '<script>try{new QRCode(document.getElementById("q"),{text:' + JSON.stringify(code) + ',width:260,height:260,correctLevel:QRCode.CorrectLevel.M});}catch(e){document.getElementById("q").textContent="QR 圖產生失敗，請用下面的文字";}</script>' +
    '</div>';
  SpreadsheetApp.getUi().showModalDialog(HtmlService.createHtmlOutput(html).setWidth(420).setHeight(570), 'Point PDA 設定碼');
}
