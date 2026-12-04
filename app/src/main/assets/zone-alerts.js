/* Read-only stock clocks from server syncs, exact capacities/deadlines from
   the map's committed timer models. Never send game actions or change state. */
(function () {
  if (window.__yakZoneAlerts) return;
  var bridge = window.YakZoneBridge, Native = window.WebSocket;
  if (!bridge || !Native) return;
  window.__yakZoneAlerts = true;
  var tiers = ['common', 'uncommon', 'exotic'];
  var lastPins = '';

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

  function onState(msg) {
    var hunting = msg && msg.state && msg.state.hunting;
    var serverTime = msg && msg.serverTime;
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
    var arrivals = hunting.arrivals;
    var dueAt = arrivals && arrivals.schedule && arrivals.schedule.dueAt;
    var farm = null;
    if (dueAt != null && (typeof dueAt !== 'number' || !isFinite(dueAt))) {
      console.warn('YakBrowser: ignoring an invalid farm arrival time.');
    } else if (arrivals && !arrivals.standing && typeof dueAt === 'number' && dueAt > serverTime) {
      farm = {at:dueAt, remaining:dueAt-serverTime};
    }
    bridge.postMessage(JSON.stringify({
      stock:{serverTime:serverTime, devTimeScale:hunting.devTimeScale, zones:zones}, farm:farm
    }));
    // Let React commit the new stock before reading its derived pin models.
    lastPins = '';
  }

  function Watched(url, protocols) {
    var ws = protocols === undefined ? new Native(url) : new Native(url, protocols);
    ws.addEventListener('message', function (e) {
      try {
        if (typeof e.data !== 'string' || e.data.indexOf('"state"') < 0) return;
        var msg = JSON.parse(e.data);
        if (msg && msg.type === 'state') onState(msg);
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
