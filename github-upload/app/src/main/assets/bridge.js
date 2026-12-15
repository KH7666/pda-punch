(function () {
  'use strict';
  if (window.top !== window || location.origin !== 'https://sp.spx.shopee.tw' || !window.PunchNative) return;
  if (window.__storePunchBridgeInstalled) return;
  window.__storePunchBridgeInstalled = true;

  var pending = Object.create(null);
  var sequence = 0;
  var openHandler = null;
  var host = {
    cfg: {
      station: '', toPackName: '', toPackId: '',
      dupMinutes: 10, successSeconds: 30, successStay: false,
      autoOpen: false, printSticker: true
    },
    uiVersion: '__EMBEDDED_UI_VERSION__',
    uiSource: '內建',
    isPda: true,
    autoOpen: __PDA_AUTO_OPEN__,
    send: send,
    storeGet: storeGet,
    storeSet: storeSet,
    onOpen: function (callback) { openHandler = callback; },
    reload: reload
  };

  window.PunchNative.onmessage = function (event) {
    var envelope;
    try { envelope = JSON.parse(event.data || '{}'); } catch (ignore) { return; }
    var slot = pending[envelope.id];
    if (!slot) return;
    clearTimeout(slot.timer);
    delete pending[envelope.id];
    var result = envelope.result || null;
    if (result && result.uiVersion) host.uiVersion = result.uiVersion;
    if (result && result.uiSource) host.uiSource = result.uiSource;
    slot.resolve(result);
  };

  function send(message) {
    return request(message);
  }

  function request(message) {
    return new Promise(function (resolve) {
      var id = String(Date.now()) + '_' + String(++sequence);
      var timer = setTimeout(function () {
        delete pending[id];
        resolve({ ok: false, error: 'App 連線逾時' });
      }, 25000);
      pending[id] = { resolve: resolve, timer: timer };
      try {
        window.PunchNative.postMessage(JSON.stringify({ id: id, message: message }));
      } catch (error) {
        clearTimeout(timer);
        delete pending[id];
        resolve({ ok: false, error: 'App 橋接暫時無法使用' });
      }
    });
  }

  function storeGet() {
    return request({ type: 'punchStoreGet' }).then(function (result) {
      return result && result.ok ? result.store : null;
    });
  }

  function storeSet(value) {
    return request({ type: 'punchStoreSet', store: value || {} }).then(function (result) {
      return !!(result && result.ok);
    });
  }

  function reload(open) {
    return request({ type: 'punchUiReload' }).then(function (result) {
      if (!result || !result.ok || !result.code) return false;
      try {
        window.eval(result.code + '\n//# sourceURL=store-punch-cloud-ui.js');
        host.uiVersion = result.version || host.uiVersion;
        host.uiSource = result.source || '雲端';
        if (typeof window.__punchUiMain !== 'function') throw new Error('UI entry point missing');
        window.__punchUiMain(host);
        if (open) setTimeout(function () { if (openHandler) openHandler(); }, 0);
        return true;
      } catch (error) {
        return request({ type: 'punchUiMarkBad', version: result.version || '' }).then(function () {
          return request({ type: 'punchUiReload' }).then(function (fallback) {
            if (!fallback || !fallback.ok || !fallback.code || fallback.source !== '內建') return false;
            try {
              window.eval(fallback.code + '\n//# sourceURL=store-punch-embedded-ui.js');
              host.uiVersion = fallback.version || '__EMBEDDED_UI_VERSION__';
              host.uiSource = '內建';
              if (typeof window.__punchUiMain !== 'function') return false;
              window.__punchUiMain(host);
              if (open) setTimeout(function () { if (openHandler) openHandler(); }, 0);
              return true;
            } catch (ignored) { return false; }
          });
        });
      }
    });
  }

  window.__storePunchOpen = function () { if (openHandler) openHandler(); };
  window.__storePunchHost = host;
  if (typeof window.__punchUiMain === 'function') window.__punchUiMain(host);
}());
