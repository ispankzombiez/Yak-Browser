/* Read-only bin observations. No game actions or network submissions. */
(function () {
  if (window.__yakBinAlerts || !window.YakZoneBridge) return;
  window.__yakBinAlerts = true;

  var store, unsubscribe, models, modelPromise, lastSent = 0, lastItems = {};
  var playerId, playerHash, hashPending;
  var ID = /^bin:[a-z0-9-]{1,40}$/;
  var modulePath = /^https:\/\/yakkamon\.com\/assets\/yakkamonListings-[A-Za-z0-9_-]+\.js$/;
  // These are the game's tiny, pure bin-list and bin-capacity adapters. A
  // strict shape check means a site update fails closed instead of invoking
  // an unrelated export or silently guessing a player's capacity.
  var listShape = /^function\w+\((\w+)\)\{returnObject\.keys\(\w+\)\.flatMap\((\w+)=>\w+\(\1,\2\)\?\?\[\]\)\}$/;
  var capacityShape = /^function\w+\((\w+),(\w+)\)\{return\w+\(\1,\2\.slice\(4\)\)\}$/;

  function resolveModels() {
    if (models) return Promise.resolve(models);
    if (modelPromise) return modelPromise;
    if (!window.performance || !window.performance.getEntriesByType) return Promise.resolve(null);
    var resources = window.performance.getEntriesByType('resource');
    var paths = resources.map(function (entry) { return entry.name; }).filter(function (name) {
      return modulePath.test(name);
    });
    if (!paths.length) return Promise.resolve(null);
    try {
      // Avoid parsing dynamic import on older WebViews until the feature is
      // available. This imports an already-loaded public game module only;
      // no player data is sent to it or to the network.
      var load = new Function('url', 'return import(url)');
      modelPromise = load(paths[paths.length - 1]).then(function (module) {
        var lists = [], capacities = [];
        Object.keys(module).forEach(function (key) {
          var fn = module[key];
          if (typeof fn !== 'function') return;
          var source = Function.prototype.toString.call(fn).replace(/\s+/g, '');
          if (listShape.test(source)) lists.push(fn);
          if (capacityShape.test(source)) capacities.push(fn);
        });
        if (lists.length !== 1 || capacities.length !== 1) return null;
        models = {list: lists[0], capacity: capacities[0]};
        return models;
      }).catch(function () {
        console.warn('YakBrowser: could not read the game bin model.');
        return null;
      }).then(function (value) { modelPromise = null; return value; });
      return modelPromise;
    } catch (e) {
      console.warn('YakBrowser: bin model access is unavailable in this WebView.');
      return Promise.resolve(null);
    }
  }

  function observe() {
    if (!store || !models) return;
    try {
      var state = store.getState();
      if (!state || !state.bins || !state.bins.contents || !state.expansions || !state.storage ||
          !state.assignments || !(state.assignments.settledAt > 0) ||
          !state.player || typeof state.player.id !== 'string' || !state.player.id) return;
      if (state.player.id !== playerId) {
        playerId = state.player.id;
        playerHash = null;
        hashPending = null;
        lastSent = 0;
        lastItems = {};
      }
      if (!playerHash) {
        if (!hashPending && window.crypto && window.crypto.subtle && typeof TextEncoder === 'function') {
          var id = playerId;
          hashPending = window.crypto.subtle.digest('SHA-256', new TextEncoder().encode(id)).then(function (digest) {
            if (playerId !== id) return;
            playerHash = Array.from(new Uint8Array(digest)).map(function (byte) {
              return byte.toString(16).padStart(2, '0');
            }).join('');
            hashPending = null;
            observe();
          }).catch(function () {
            hashPending = null;
            console.warn('YakBrowser: could not isolate bin observations by player.');
          });
        }
        return;
      }
      var bins = models.list(state.expansions.level);
      if (!Array.isArray(bins) || bins.length > 64) return;
      var items = [], nextItems = {}, decreased = false;
      for (var i = 0; i < bins.length; i++) {
        var bin = bins[i];
        if (!bin || typeof bin.id !== 'string' || !ID.test(bin.id) ||
            typeof bin.kind !== 'string' || bin.id !== 'bin:' + bin.kind || nextItems[bin.id]) return;
        var capacity = models.capacity(state, bin.id), contents = state.bins.contents[bin.id] || {};
        var values = Object.values(contents), amount = 0;
        if (!Number.isSafeInteger(capacity) || capacity < 1 || capacity > 1000000000) return;
        for (var j = 0; j < values.length; j++) {
          if (!Number.isSafeInteger(values[j]) || values[j] < 0) return;
          amount += values[j];
        }
        if (!Number.isSafeInteger(amount) || amount > capacity) return;
        var item = {id: bin.id, kind: bin.kind, amount: amount, capacity: capacity};
        if (lastItems[bin.id] && (amount < lastItems[bin.id].amount ||
            capacity !== lastItems[bin.id].capacity)) decreased = true;
        nextItems[bin.id] = item;
        items.push(item);
      }
      var now = Date.now();
      if (!decreased && now >= lastSent && now - lastSent < 15000) return;
      window.YakZoneBridge.postMessage(JSON.stringify({bins: {player: playerHash, observedAt: now, items: items}}));
      lastSent = now;
      lastItems = nextItems;
    } catch (e) {
      console.warn('YakBrowser: could not read bin observations.');
    }
  }

  function watch(candidate) {
    if (!candidate || candidate === store || typeof candidate.getState !== 'function' ||
        typeof candidate.getInitialState !== 'function' || typeof candidate.subscribe !== 'function') return false;
    var state = candidate.getState();
    if (!state || !state.bins || !state.bins.contents || !state.assignments || !state.storage) return false;
    if (unsubscribe) unsubscribe();
    store = candidate;
    lastSent = 0;
    lastItems = {};
    unsubscribe = store.subscribe(observe);
    resolveModels().then(observe);
    return true;
  }

  function findStore() {
    if (store) { if (!models) resolveModels().then(observe); return; }
    var root = document.getElementById('react-root');
    if (!root) return;
    var nodes = root.querySelectorAll('*');
    for (var i = 0; i < nodes.length; i++) {
      var key = Object.keys(nodes[i]).find(function (name) { return name.indexOf('__reactFiber$') === 0; });
      var fiber = key && nodes[i][key];
      for (var depth = 0; fiber && depth < 40; depth++, fiber = fiber.return) {
        for (var hook = fiber.memoizedState, n = 0; hook && n < 80; hook = hook.next, n++) {
          var value = hook.memoizedState;
          var candidate = Array.isArray(value) && Array.isArray(value[1]) && value[1][0];
          if (watch(candidate)) return;
        }
      }
    }
  }

  var queued = false;
  function queueFind() {
    if (queued || (store && models)) return;
    queued = true;
    var schedule = window.requestAnimationFrame || function (fn) { return setTimeout(fn, 0); };
    schedule(function () { queued = false; findStore(); });
  }
  if (typeof MutationObserver !== 'undefined') {
    new MutationObserver(queueFind).observe(document, {childList: true, subtree: true});
  }
  document.addEventListener('visibilitychange', function () { queueFind(); observe(); });
  window.setInterval(function () { findStore(); observe(); }, 30000);
  queueFind();
})();
