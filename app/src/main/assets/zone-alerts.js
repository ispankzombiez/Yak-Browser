/* Read-only stock clocks from server syncs and live client stock, exact capacities/deadlines from
   the map's committed timer models. Never send game actions or change state. */
(function () {
  if (window.__yakZoneAlerts) return;
  var bridge = window.YakZoneBridge, Native = window.WebSocket;
  if (!bridge || !Native) return;
  window.__yakZoneAlerts = true;
  var tiers = ['common', 'uncommon', 'exotic'];
  var lastPins = '';
  var lastStock = '', lastStockTime = 0;
  var serverClock = 0, clockReceivedAt = 0;
  var watchedStore, unsubscribe;

  function reportClientStock() {
    try {
      if (!watchedStore || !serverClock) return;
      var state = watchedStore.getState();
      if (!state || !state.hunting) return;
      var now = serverClock + Math.max(0, Date.now() - clockReceivedAt);
      reportStock(state.hunting, Math.max(now, lastStockTime + 1), true);
    } catch (err) {
      console.warn('YakBrowser: failed to report current client stock.');
    }
  }

  function watchStore(hook) {
    var value = hook.memoizedState;
    var store = Array.isArray(value) && Array.isArray(value[1]) && value[1][0];
    if (!store || typeof store.getState !== 'function' || typeof store.subscribe !== 'function' ||
        typeof store.getInitialState !== 'function' || store === watchedStore) return;
    if (unsubscribe) unsubscribe();
    watchedStore = store;
    unsubscribe = store.subscribe(reportClientStock);
    reportClientStock();
  }

  function reportPins() {
    var pins = {};
    var buttons = document.querySelectorAll('button[aria-label]');
    for (var i = 0; i < buttons.length; i++) {
      var button = buttons[i];
      var bar = button.querySelector('span[style*="width"]');
      if (!bar) continue;
      var key = Object.keys(bar).find(function (k) { return k.indexOf('__reactFiber$') === 0; });
      var fiber = key && bar[key], root = fiber;
      for (var depth = 0; root && root.return && depth < 100; depth++) root = root.return;
      if (root && root.stateNode && root.stateNode.current !== root && fiber.alternate) fiber = fiber.alternate;
      for (var level = 0; fiber && level < 12; level++, fiber = fiber.return) {
        var id = fiber.memoizedProps && fiber.memoizedProps.zone;
        if (typeof id !== 'string') continue;
        // The map calls the original Safari ground "clover".
        if (id === 'clover') id = 'safari';
        for (var hook = fiber.memoizedState, n = 0; hook && n < 50; hook = hook.next, n++) {
          var model = hook.memoizedState;
          watchStore(hook);
          if (!model || typeof model.capacity !== 'number' || typeof model.full !== 'boolean' ||
              typeof model.held !== 'number') continue;
          pins[id] = {
            name: button.getAttribute('aria-label'), capacity: model.capacity,
            held: model.held, full: model.full,
            fullAt: model.fullAt == null ? null : model.fullAt
          };
          break;
        }
        break;
      }
    }
    var json = JSON.stringify({pins: pins});
    if (Object.keys(pins).length && json !== lastPins) {
      lastPins = json;
      bridge.postMessage(json);
    }
  }

  function reportStock(hunting, serverTime, onlyChanged) {
    if (!hunting || typeof serverTime !== 'number' || !isFinite(serverTime)) {
      console.warn('YakBrowser: arrival state has no valid hunting data or server clock.');
      return;
    }
    var zones = {}, grounds = hunting.grounds || {};
    Object.keys(grounds).forEach(function (id) {
      var g = grounds[id];
      if (!g || !g.stockClocks) return;
      var held = {common:0, uncommon:0, exotic:0};
      var residents = (g.residents || []).filter(function (r) { return !r.needed; });
      residents.forEach(function (r) { if (tiers.indexOf(r.tier) >= 0) held[r.tier]++; });
      zones[id] = {
        seed:g.seed, anchor:g.stockAnchor == null ? g.stockClocks.exotic : g.stockAnchor,
        clocks:g.stockClocks, held:held,
        residents:residents.map(function (r) { return r.serial; }).sort(function (a,b) { return a-b; })
      };
    });
    var data = {devTimeScale:hunting.devTimeScale, zones:zones};
    var signature = JSON.stringify(data);
    if (onlyChanged && signature === lastStock) return;
    bridge.postMessage(JSON.stringify({stock:{
      serverTime:serverTime, devTimeScale:data.devTimeScale, zones:data.zones
    }}));
    lastStock = signature;
    lastStockTime = Math.max(lastStockTime, serverTime);
    // Let React commit the new stock before reading its derived pin models.
    lastPins = '';
  }

  function Watched(url, protocols) {
    var ws = protocols === undefined ? new Native(url) : new Native(url, protocols);
    ws.addEventListener('message', function (e) {
      try {
        if (typeof e.data !== 'string') return;
        var msg = JSON.parse(e.data);
        if (msg && typeof msg.serverTime === 'number' && isFinite(msg.serverTime) && msg.serverTime > 0) {
          serverClock = msg.serverTime;
          clockReceivedAt = Date.now();
        }
        // Captures can update the client store after an ack without a new "state" envelope.
        if (msg && msg.state && msg.state.hunting) reportStock(msg.state.hunting, msg.serverTime, false);
        if (watchedStore) Promise.resolve().then(reportClientStock);
      } catch (err) {
        console.warn('YakBrowser: failed to read or report an arrival state message.');
      }
    });
    return ws;
  }
  Watched.prototype = Native.prototype;
  ['CONNECTING', 'OPEN', 'CLOSING', 'CLOSED'].forEach(function (k) { Watched[k] = Native[k]; });
  window.WebSocket = Watched;
  if (typeof MutationObserver !== 'undefined') {
    new MutationObserver(reportPins).observe(document, {
      childList:true, subtree:true, characterData:true, attributes:true, attributeFilter:['style']
    });
    document.addEventListener('visibilitychange', reportPins);
    reportPins();
  }
})();
