/*
 * YakBrowser - forced-landscape orientation SPOOF for a portrait-locked app.
 *
 * The activity is locked to PORTRAIT (when the orientation lock setting is
 * ON), but the Yakkamon game refuses to run in portrait: it renders a
 * "Turn your phone — Yakkamon plays in landscape." gate when this matches:
 *
 *     window.matchMedia("(orientation: portrait) and (pointer: coarse)")
 *
 * A plain orientation override is not enough, because that gate uses a
 * COMPOUND media query that a simple true/false swap cannot cover. Instead,
 * every orientation clause inside any media query is rewritten to a clause the
 * engine evaluates natively:
 *
 *     (orientation: landscape)  -> (min-width: 0px)        (always true)
 *     (orientation: portrait)   -> (min-width: 99999999px) (always false)
 *
 * The rest of the query (pointer: coarse, display-mode, etc.) is still
 * evaluated against the real viewport, and MediaQueryList change events keep
 * working, because the rewritten query is handed to the native matchMedia.
 *
 * Direct orientation signals are also spoofed:
 *
 *   1. window.orientation (legacy)              -> 0
 *   2. screen.orientation.type / .angle         -> 'landscape-primary' / 0
 *
 * (The real viewport stays portrait — only the orientation *reports* lie.)
 *
 * A small portrait-only LAYOUT fix is also applied (section 4): the game's
 * bottom item bar is centred while the chat/plant/settings buttons (including
 * the moon timer pill) are anchored to the right edge. In a real landscape
 * viewport (~832 CSS px wide) the two never touch, but in our portrait
 * viewport (~384 px) they exceed the available width and collide. The bar is
 * pinned to the HUD's left edge and fitted to the measured space before the
 * right-side controls. The right cluster is zoomed slightly as before.
 *
 * The overworld's bottom action row (hint bubble + Move / Dig up / Done)
 * is laid out for landscape widths too: its fixed-width buttons run past
 * the right screen edge in portrait. Section 4c measures that row, lets the
 * hint bubble give up space first (its text wraps, the font size stays) and
 * scales the buttons down by whatever is left, so every option stays on
 * screen and tappable.
 *
 * A second portrait-only fix (section 5) handles the game's wide windows
 * (Workshop, Shop, Squad, Quests, ...): they are two-column layouts that the
 * game lays out for landscape widths, and whose detail/action column is
 * literally hidden below the game's 640 CSS px `sm` breakpoint. Full-screen
 * menus are reflowed at their natural size, with stacked panes and scrolling
 * where needed. Other oversized windows retain a scaled fallback.
 *
 * It is injected at document start (before any page script) and is idempotent:
 * a guard flag prevents double installation if injected more than once.
 * It is NOT installed at all when the orientation lock is turned off.
 */
/*
 * PORTRAIT CAMERA WIDENING (boot-critical, runs first).
 *
 * The game boots its Phaser camera at window.innerWidth x window.innerHeight,
 * and its battle/gym layout centres the field with the team benches OUTSIDE
 * it (player bench left of the field, enemy bench right). Landscape phones
 * the game was designed for are ~768-832 CSS px wide, so the whole board
 * fits; at our portrait width (~384 px) the player's leftmost bench
 * Yakkamon lands at negative x and is cut off at the screen edge.
 *
 * So the page's JS is told the viewport is at least MIN_CAMERA_W px wide —
 * in exact proportion (height scales with width) so the canvas downscale
 * stays uniform. The game renders a wider world slice; the canvas CSS is
 * pinned back to the real viewport, which zooms the scene out slightly
 * (~83% on a 384 px phone) instead of cutting anything off.
 * World-coordinate DOM overlays use that same display ratio so health
 * labels and placement markers stay attached to the canvas sprites.
 * Battles use a wider 640 px minimum for three Yakkamon on each side.
 * The renderer is resized before scene start; other scenes retain 460 px.
 * The optional top/bottom formation instead uses native portrait dimensions.
 *
 * The decision is made per read from documentElement.clientWidth/Height
 * (the real layout viewport), because at document-start the layout isn't
 * done yet: clientWidth is 0, and the pre-parse fallback (980 px) would
 * look "wide enough". Before layout, the captured pre-parse size is
 * reported unchanged. Only JS readers of innerWidth/innerHeight see the
 * widened values: CSS media queries, layout, and this script's own
 * sections all use documentElement.clientWidth/Height directly.
 */
(function () {
  'use strict';

  if (window.__yakCameraSpoof) {
    return;
  }
  window.__yakCameraSpoof = true;

  var MIN_CAMERA_W = 460;
  var MIN_BATTLE_CAMERA_W = 640;
  var yakBattleCamera = false;
  var yakBattleSystem;
  var yakTopBottomBattle = false;
  /* 460 leaves the leftmost bench Yakkamon ~13 CSS px clear of the edge on
     a 384 px phone (~18 px on narrower ones) at ~83% zoom. */
  var yakCamEarlyW = window.innerWidth;
  var yakCamEarlyH = window.innerHeight;
  var yakCamStyleDone = false;

  function yakCamSize(wantWidth) {
    var d = document.documentElement;
    var w = (d && d.clientWidth) || 0;
    var h = (d && d.clientHeight) || 0;
    var minimumWidth = yakBattleCamera
      ? (yakTopBottomBattle ? w : MIN_BATTLE_CAMERA_W) : MIN_CAMERA_W;
    /* Pre-layout or landscape: report the real values, no spoof. */
    if (!w || !h || h < w || w >= minimumWidth) {
      return wantWidth ? (w || yakCamEarlyW) : (h || yakCamEarlyH);
    }
    if (!yakCamStyleDone) {
      yakCamStyleDone = true;
      try {
        var st = document.createElement('style');
        st.textContent =
          'canvas { width: 100% !important; height: 100% !important; }';
        (document.head || d).appendChild(st);
      } catch (e) {
        /* style is best-effort; the spoof itself continues */
      }
    }
    if (wantWidth) {
      return minimumWidth;
    }
    return Math.round(h * minimumWidth / w);
  }

  function yakWantsTopBottomBattle() {
    var d = document.documentElement;
    return d && d.clientHeight >= d.clientWidth && d.hasAttribute('data-yak-battle-tb');
  }

  function yakBattleRowHome(scene, side) {
    var scale = scene.game.scale;
    var width = scale.width * scale.zoom;
    var height = scale.height * scale.zoom;
    var count = side === 'player' ? scene.teamCap() : scene.order.enemy.length;
    var direction = side === 'player' ? 1 : -1;
    return {
      x: Math.round(width / 2 + direction * scene.lineStep() * (Math.max(1, count) - 1) / 2),
      y: Math.round(side === 'player' ? Math.min(height * 0.66, height - 180) : height * 0.32)
    };
  }

  function yakHookBattleStage(scene, nativeHome) {
    var ground = scene.ground;
    if (ground && !ground.__yakRowStage) {
      ground.__yakRowStage = true;
      var place = ground.place;
      var destroy = ground.destroy;
      ground.place = function (viewport, artScale) {
        var result = place.apply(this, arguments);
        if (!scene.__yakTopBottomBattle) {
          if (this.__yakBottomLane) this.__yakBottomLane.setVisible(false);
          return result;
        }
        var enemy = scene.homeOf('enemy'), player = scene.homeOf('player');
        var delta = enemy.y - nativeHome.call(scene, 'enemy').y;
        var lane = this.lane;
        lane.setY(lane.y + delta);
        this.fill.setTilePosition(this.fill.tilePositionX, this.fill.tilePositionY - delta / artScale);
        if (!this.__yakBottomLane) {
          this.__yakBottomLane = scene.add.tileSprite(lane.x, lane.y, lane.width, lane.height, lane.texture.key, lane.frame.name)
            .setOrigin(lane.originX, lane.originY).setDepth(lane.depth)
            .setScrollFactor(lane.scrollFactorX, lane.scrollFactorY);
        }
        this.__yakBottomLane.setVisible(true).setPosition(lane.x, lane.y + player.y - enemy.y)
          .setSize(lane.width, lane.height).setTileScale(lane.tileScaleX, lane.tileScaleY)
          .setTilePosition(lane.tilePositionX, lane.tilePositionY);
        return result;
      };
      ground.destroy = function () {
        if (this.__yakBottomLane) {
          this.__yakBottomLane.destroy();
          this.__yakBottomLane = null;
        }
        return destroy.apply(this, arguments);
      };
    }
    var designer = scene.designer;
    if (designer && !designer.__yakRowStage) {
      designer.__yakRowStage = true;
      var layout = designer.layout;
      designer.layout = function (point, artScale) {
        if (scene.__yakTopBottomBattle) {
          point = {x: point.x, y: point.y + scene.homeOf('enemy').y - nativeHome.call(scene, 'enemy').y};
        }
        return layout.call(this, point, artScale);
      };
    }
  }

  function yakHookBattleRows(scene) {
    if (scene.__yakBattleRows) return true;
    if (typeof scene.homeOf !== 'function' || typeof scene.placeStage !== 'function' ||
        typeof scene.teamCap !== 'function' || typeof scene.lineStep !== 'function' ||
        typeof scene.fighterOf !== 'function' || typeof scene.presentFast !== 'function' ||
        typeof scene.presentCharge !== 'function' || typeof scene.throwPlanFor !== 'function') {
      console.warn('[YakBrowser] Could not apply top/bottom battles: unsupported battle layout.');
      return false;
    }
    scene.__yakBattleRows = true;
    var home = scene.homeOf, stage = scene.placeStage;
    scene.homeOf = function (side) {
      return this.__yakTopBottomBattle ? yakBattleRowHome(this, side) : home.apply(this, arguments);
    };
    scene.placeStage = function () {
      if (this.__yakTopBottomBattle) yakHookBattleStage(this, home);
      return stage.apply(this, arguments);
    };
    var fighterOf = scene.fighterOf;
    scene.fighterOf = function () {
      var fighter = fighterOf.apply(this, arguments);
      if (!fighter || fighter.__yakRowMotion) return fighter;
      fighter.__yakRowMotion = true;
      var here = fighter.here, jab = fighter.jab, lunge = fighter.lunge;
      fighter.here = function () {
        if (!scene.__yakTopBottomBattle) return here.apply(this, arguments);
        var travel = -this.offset.x - this.knock.x;
        this.place(this.home.x, this.home.y + this.offset.y + travel);
        this.shadow.setY(Math.round(this.home.y + travel));
      };
      fighter.jab = function (distance, impact) {
        return jab.call(this, scene.__yakTopBottomBattle && this.__yakStrikeDistance !== undefined
          ? this.__yakStrikeDistance : distance, impact);
      };
      fighter.lunge = function (distance, windup, strike, impact) {
        var target = this.__yakStrikeTarget;
        delete this.__yakStrikeTarget;
        if (scene.__yakTopBottomBattle && target) {
          var from = this.centrePoint(), to = target.centrePoint();
          distance = Math.hypot(to.x - from.x, to.y - from.y);
        }
        return lunge.call(this, distance, windup, strike, impact);
      };
      return fighter;
    };
    ['presentFast', 'presentCharge'].forEach(function (name) {
      var present = scene[name];
      scene[name] = function (event) {
        var fighter = this.fighters.get(event.unitId), target = this.fighters.get(event.targetId);
        if (!this.__yakTopBottomBattle || !fighter || !target) return present.apply(this, arguments);
        if (name === 'presentCharge') {
          if (event.move.power > 0 && event.move.reach === 'melee') fighter.__yakStrikeTarget = target;
          return present.apply(this, arguments);
        }
        var from = fighter.centrePoint(), to = target.centrePoint();
        fighter.__yakStrikeDistance = Math.hypot(to.x - from.x, to.y - from.y);
        try {
          return present.apply(this, arguments);
        } finally {
          delete fighter.__yakStrikeDistance;
        }
      };
    });
    var throwPlan = scene.throwPlanFor;
    scene.throwPlanFor = function () {
      if (!this.__yakTopBottomBattle) return throwPlan.apply(this, arguments);
      // Reuse the game's range/obstruction rules along the vertical battle axis.
      var view = Object.create(this);
      view.fighters = new Map();
      this.fighters.forEach(function (fighter, id) {
        var projected = Object.create(fighter);
        projected.homePoint = function () {
          var point = fighter.homePoint();
          return {x: point.y, y: point.x};
        };
        view.fighters.set(id, projected);
      });
      return throwPlan.apply(view, arguments);
    };
    return true;
  }

  function yakResizeSceneCamera(system) {
    var scale = system.game.scale;
    if (!scale || typeof scale.resize !== 'function' || !(scale.zoom > 0)) {
      console.warn('[YakBrowser] Could not fit scene camera: unsupported renderer scale.');
      return false;
    }
    var width = Math.round(yakCamSize(true) / scale.zoom);
    var height = Math.round(yakCamSize(false) / scale.zoom);
    if (scale.width !== width || scale.height !== height) scale.resize(width, height);
    return true;
  }

  function yakStartSceneCamera(system) {
    var battle = system.settings.key === 'DuelBattleScene';
    if (system.settings.key === 'BootScene' || system.settings.key === 'ReactPageScene') return;
    yakBattleSystem = battle ? system : null;
    yakTopBottomBattle = !!(battle && yakWantsTopBottomBattle() && yakHookBattleRows(system.scene));
    if (battle) {
      system.scene.__yakTopBottomBattle = yakTopBottomBattle;
    }
    yakBattleCamera = battle;
    yakResizeSceneCamera(system);
  }

  function yakApplyBattleRows() {
    var system = yakBattleSystem;
    if (!system || !system.isActive() || system.scene.phase !== 'prep') return;
    var scene = system.scene;
    var enabled = !!yakWantsTopBottomBattle();
    if (enabled === yakTopBottomBattle || (enabled && !yakHookBattleRows(scene))) return;
    yakTopBottomBattle = enabled;
    scene.__yakTopBottomBattle = enabled;
    scene.cancelBodyDrag();
    if (!yakResizeSceneCamera(system)) return;
    scene.cameras.main.centerOn(yakCamSize(true) / 2, yakCamSize(false) / 2);
    scene.layout();
    scene.standActives();
    scene.syncHud();
  }

  var yakBattleSettings = new MutationObserver(yakApplyBattleRows);
  yakBattleSettings.observe(document, {attributes: true, subtree: true, attributeFilter: ['data-yak-battle-tb']});

  function yakHookSceneCamera(phaser) {
    if (!phaser || !phaser.Scenes || !phaser.Scenes.Systems) {
      console.warn('[YakBrowser] Could not fit battle camera: unsupported Phaser scenes.');
      return;
    }
    var prototype = phaser.Scenes.Systems.prototype;
    var start = prototype.start;
    if (typeof start !== 'function') {
      console.warn('[YakBrowser] Could not fit battle camera: scene start is unavailable.');
      return;
    }
    if (start.__yakSceneCamera) return;
    prototype.start = function () {
      yakStartSceneCamera(this);
      return start.apply(this, arguments);
    };
    prototype.start.__yakSceneCamera = true;
  }

  // Phaser exports its namespace before constructing the game. Hook the
  // public scene lifecycle then, rather than resizing after battle UI mounts.
  try {
    var yakPhaser = window.Phaser;
    if (yakPhaser) yakHookSceneCamera(yakPhaser);
    Object.defineProperty(window, 'Phaser', {
      configurable: true,
      enumerable: true,
      get: function () { return yakPhaser; },
      set: function (value) {
        yakPhaser = value;
        yakHookSceneCamera(value);
      }
    });
  } catch (e) {
    console.warn('[YakBrowser] Could not register battle camera fitting:', e);
  }

  try {
    Object.defineProperty(window, 'innerWidth', {
      configurable: true,
      get: function () {
        return yakCamSize(true);
      }
    });
    Object.defineProperty(window, 'innerHeight', {
      configurable: true,
      get: function () {
        return yakCamSize(false);
      }
    });
  } catch (e) {
    /* readonly in this engine; carry on unspoofed */
  }
})();

(function () {
  'use strict';

  if (window.__yakOrientationOverride) {
    return;
  }
  window.__yakOrientationOverride = true;

  var LANDSCAPE_TYPE = 'landscape-primary';
  var LANDSCAPE_ANGLE = 0;

  /* 1. Legacy window.orientation ------------------------------------------------ */
  try {
    Object.defineProperty(window, 'orientation', {
      configurable: true,
      get: function () {
        return LANDSCAPE_ANGLE;
      }
    });
  } catch (e) {
    /* readonly in this engine; carry on */
  }

  /* 2. Screen Orientation API ---------------------------------------------------- */
  var screenOrientation = {
    type: LANDSCAPE_TYPE,
    angle: LANDSCAPE_ANGLE,
    onchange: null,
    /* Orientation lock always succeeds: the site is permanently "landscape". */
    lock: function () {
      return Promise.resolve();
    },
    unlock: function () {
      /* no-op: nothing to unlock */
    },
    /* The reported orientation never changes while the lock is on, so no
       'change' events ever need to fire. */
    addEventListener: function () {},
    removeEventListener: function () {},
    dispatchEvent: function () {
      return true;
    },
    addListener: function () {},
    removeListener: function () {},
    hasListener: function () {
      return false;
    }
  };
  try {
    Object.defineProperty(window.screen, 'orientation', {
      configurable: true,
      get: function () {
        return screenOrientation;
      }
    });
  } catch (e) {
    try {
      window.screen.orientation = screenOrientation;
    } catch (ignored) {
      /* nothing else we can do */
    }
  }

  /* 3. Media queries: rewrite orientation clauses, incl. compound queries ------- */
  if (typeof window.matchMedia === 'function') {
    var nativeMatchMedia = window.matchMedia.bind(window);

    // Matches "(orientation: portrait)" / "(orientation: landscape)", including
    // extra whitespace and the -webkit- prefix variant.
    var ORIENTATION_CLAUSE =
      /\(\s*(?:-webkit-)?orientation\s*:\s*(portrait|landscape)\s*\)/gi;

    var ALWAYS_TRUE = '(min-width: 0px)';
    var ALWAYS_FALSE = '(min-width: 99999999px)';

    window.matchMedia = function (query) {
      if (typeof query !== 'string' || query.indexOf('orientation') === -1) {
        return nativeMatchMedia(query);
      }

      var rewritten = query.replace(ORIENTATION_CLAUSE, function (_match, word) {
        // Under the forced-landscape lie: landscape clauses are true,
        // portrait clauses are false.
        return String(word).toLowerCase() === 'landscape'
          ? ALWAYS_TRUE
          : ALWAYS_FALSE;
      });

      if (rewritten === query) {
        return nativeMatchMedia(query); // no orientation clause; untouched
      }
      return nativeMatchMedia(rewritten);
    };
  }

  /* 4. Portrait layout fix: bottom bar vs. right-side button cluster ----------- */
  var yakFitBottomBar = (function () {
    // The tray width changes with game controls (the orb adds another 56px).
    // Measure instead of assuming a 248px tray and a fixed -64px offset.
    // Zoom the contents only when needed; the optional 1.18x enlargement on
    // the tray still applies, but cannot push controls outside the HUD.
    var EDGE_PX = 4;
    var GAP_PX = 4;
    var CLUSTER_ZOOM = 0.78;
    var TRAY = 'div[class*="absolute bottom-0 left-1/2"]:not([class*="z-20"])';
    var GROUP = 'div.absolute.bottom-3.right-3.flex.items-center';
    var style = document.createElement('style');
    style.textContent =
      '@media (orientation: portrait) {' +
      GROUP + ' { zoom: ' + CLUSTER_ZOOM + ' !important; }' +
      TRAY + ' { left: 0 !important; translate: none !important; }' +
      TRAY + ':not([data-yak-bottom-fit]) { visibility: hidden !important; }' +
      '}';
    (document.head || document.documentElement).appendChild(style);

    var resizeObserver = typeof ResizeObserver === 'function' ? new ResizeObserver(yakFitWindows) : null;
    var resizeTargets = [];

    function observeSizes(targets) {
      if (!resizeObserver) return;
      for (var i = 0; i < resizeTargets.length; i++) {
        if (targets.indexOf(resizeTargets[i]) === -1) resizeObserver.unobserve(resizeTargets[i]);
      }
      for (var j = 0; j < targets.length; j++) {
        if (resizeTargets.indexOf(targets[j]) === -1) resizeObserver.observe(targets[j]);
      }
      resizeTargets = targets;
    }

    function update() {
      try {
        // Real layout viewport: documentElement.clientWidth ignores both the
        // JS-level camera spoof and the pre-parse fallback size.
        var vw = document.documentElement.clientWidth || window.innerWidth;
        var vh = document.documentElement.clientHeight || window.innerHeight;
        if (!vw || !vh) return;
        // Landscape viewports keep the game's own (correct) layout.
        var portrait = vh >= vw;

        var bars = document.querySelectorAll(TRAY);
        var targets = [];
        for (var i = 0; i < bars.length; i++) {
          var bar = bars[i];
          var r = bar.getBoundingClientRect();
          if (!bar.hasAttribute('data-yak-bottom-fit') && !(r.height > 40 && r.width > 150)) {
            continue;
          }
          var contents = bar.firstElementChild;
          if (!contents) continue;
          bar.style.removeProperty('margin-left');
          contents.style.removeProperty('zoom');
          targets.push(bar.parentElement);
          if (!portrait) {
            bar.removeAttribute('data-yak-bottom-fit');
            break;
          }

          r = bar.getBoundingClientRect();
          var hud = bar.parentElement.getBoundingClientRect();
          var left = Math.max(EDGE_PX, hud.left);
          var right = Math.min(vw - EDGE_PX, hud.right);
          // Include fixed gear descendants when the clock is moved up, and
          // the chat button when an enlarged tray reaches its row.
          var controls = bar.parentElement.querySelectorAll(
            'div[class*="bottom-3"][class*="right-3"], ' +
            'div[class*="bottom-3"][class*="right-3"] > *, button'
          );
          for (var k = 0; k < controls.length; k++) {
            if (bar.contains(controls[k])) continue;
            targets.push(controls[k]);
            var c = controls[k].getBoundingClientRect();
            if (c.width && c.height && c.left > vw / 2 &&
                c.top < r.bottom && c.bottom > r.top) {
              right = Math.min(right, c.left - GAP_PX);
            }
          }
          var available = right - left;
          if (available <= 0 || !r.width) {
            console.warn('YakBrowser: no space available for the bottom tray.');
            break;
          }
          var zoom = Math.min(1, available / r.width);
          if (zoom < 1) contents.style.setProperty('zoom', String(zoom), 'important');
          r = bar.getBoundingClientRect();
          bar.style.setProperty('margin-left', (left - r.left) + 'px', 'important');
          bar.setAttribute('data-yak-bottom-fit', '');
          break;
        }
        // Observe the HUD and external controls, not the tray whose size we
        // change ourselves: fitting must not trigger a ResizeObserver loop.
        observeSizes(targets);
      } catch (e) {
        console.warn('YakBrowser: bottom HUD layout failed.', e);
      }
    }

    return update;
  })();

  /* 4b. Catch celebration: native portrait layout, before its first paint. */
  (function () {
    if (window.__yakCaughtPortrait) return;
    window.__yakCaughtPortrait = true;
    var CAUGHT = '[data-yak-caught]';
    var style = document.createElement('style');
    style.textContent = [
      '@media (orientation: portrait) and (max-width: 639.98px) {',
      CAUGHT + ' {',
      '  width: calc(100% - 32px) !important; min-width: 0 !important;',
      '  height: calc(100vh - 64px) !important; max-height: 720px !important;',
      '  transform: none !important; animation: none !important; zoom: 1 !important;',
      '  align-items: stretch !important;',
      '}',
      CAUGHT + ' > button { height: 40px !important; }',
      CAUGHT + ' > div[class*="w-[32rem]"] {',
      '  width: 100% !important; height: 100% !important; min-height: 0 !important;',
      '  margin-top: 0 !important;',
      '}',
      CAUGHT + ' > div[class*="w-[32rem]"] > div.bg-paper {',
      '  flex: 1 1 0 !important; min-height: 0 !important;',
      '}',
      CAUGHT + ' div.h-52 {',
      '  flex: 1 1 0 !important; height: auto !important; min-height: 0 !important;',
      '  flex-direction: column !important; overflow-y: auto !important;',
      '  overflow-x: hidden !important; gap: 12px !important; padding: 12px !important;',
      '}',
      CAUGHT + ' div.h-52 > div[class*="w-[34%]"] { width: 100% !important; }',
      CAUGHT + ' div.h-52 > div[class*="w-[34%]"] > div:first-child {',
      '  height: auto !important; min-height: 160px !important; padding-top: 20px !important;',
      '}',
      CAUGHT + ' div.h-52 > div[class*="w-[34%]"] > div:first-child > div[class*="w-2/5"] {',
      '  max-width: 128px !important;',
      '}',
      CAUGHT + ' div.h-52 > .self-stretch { display: none !important; }',
      CAUGHT + ' div.h-52 > div.flex-1.min-w-0 {',
      '  flex: 0 0 240px !important; min-height: 0 !important; width: 100% !important;',
      '}',
      CAUGHT + ' div.h-10 { height: 96px !important; }',
      CAUGHT + ' div.h-10 > div.absolute.inset-0.flex {',
      '  flex-direction: column !important; justify-content: center !important;',
      '  align-items: stretch !important; gap: 8px !important; padding: 8px !important;',
      '}',
      CAUGHT + ' div.h-10 > div.absolute.inset-0.flex > div {',
      '  width: 100% !important; min-width: 0 !important; flex: 0 0 auto !important;',
      '}',
      // Keep late-loading fonts/icons from moving the nickname field.
      CAUGHT + ' div.h-10 > div.absolute.inset-0.flex > div:first-child > :first-child {',
      '  flex: 0 0 40% !important; min-width: 0 !important; overflow: hidden !important;',
      '}',
      CAUGHT + ' div.h-10 > div.absolute.inset-0.flex > div:first-child > div.relative {',
      '  flex: 1 1 0 !important; min-width: 0 !important;',
      '}',
      CAUGHT + ' div.h-10 div.w-36 { width: 100% !important; min-height: 32px !important; }',
      CAUGHT + ' div.h-10 > div.absolute.inset-0.flex > div:last-child > button {',
      '  flex: 1 1 0 !important; min-height: 32px !important;',
      '}',
      '}'
    ].join('\n');
    (document.head || document.documentElement).appendChild(style);

    function fitCaught() {
      var d = document.documentElement;
      if (!d || !d.clientWidth || !d.clientHeight) return;
      var portrait = d.clientWidth < 640 && d.clientHeight > d.clientWidth;
      var modals = document.querySelectorAll('div.animate-modal-in');
      for (var i = 0; i < modals.length; i++) {
        var modal = modals[i];
        if (!modal.querySelector('div.h-52 > div[class*="w-[34%]"]') ||
            !modal.querySelector('div.h-10 input')) continue;
        if (portrait) {
          // Replace only this card's legacy fit, including a popup already
          // open when the script is installed. Other modals keep their fits.
          var mark = modal.getAttribute('data-yak-fit') || '';
          if (mark.indexOf('s=') === 0 || mark.indexOf('generic-s=') === 0) {
            modal.style.removeProperty('width');
            modal.style.removeProperty('transform');
            modal.style.removeProperty('transform-origin');
          }
          modal.setAttribute('data-yak-caught', '');
          modal.setAttribute('data-yak-fit', 'native');
        } else if (modal.hasAttribute('data-yak-caught')) {
          modal.removeAttribute('data-yak-caught');
          modal.removeAttribute('data-yak-fit');
        }
      }
    }
    var observer = new MutationObserver(fitCaught);
    observer.observe(document, {childList: true, subtree: true});
    window.addEventListener('resize', fitCaught);
    fitCaught();
  })();

  /* 4c. Portrait fit: the overworld's bottom action row ------------------- */
  var yakFitActionRow = (function () {
    // The row holds the hint bubble, a flexible spacer and the action
    // buttons (Move / Dig up / Done / ...). The buttons are fixed-width and
    // the bubble carries a landscape `min-width`, so on a 384 px portrait
    // viewport the row simply runs past the right screen edge and the extra
    // options become untappable. Measured like the tray fit above: the
    // bubble gives up space first (it re-wraps instead of scaling, so the
    // hint stays readable), the buttons scale down by only what is left,
    // and every override is cleared in landscape.
    var GAP_PX = 8;
    var MIN_ZOOM = 0.5;
    var MIN_BUBBLE_PX = 120;
    var ROW = 'div[class*="bg-blue"] > div[class*="flex"][class*="items-center"][class*="gap-3"]';

    function clearRow(row) {
      row.style.removeProperty('column-gap');
      row.removeAttribute('data-yak-action-fit');
      var kids = row.children;
      for (var i = 0; i < kids.length; i++) kids[i].style.removeProperty('zoom');
      if (kids[0]) kids[0].style.removeProperty('min-width');
    }

    function update() {
      try {
        var d = document.documentElement;
        var vw = d.clientWidth || window.innerWidth;
        var vh = d.clientHeight || window.innerHeight;
        if (!vw || !vh) return;
        // Landscape keeps the game's own layout untouched (section 4 rule).
        var portrait = vh >= vw;
        var rows = document.querySelectorAll(ROW);
        for (var r = 0; r < rows.length; r++) {
          var row = rows[r];
          var kids = row.children;
          if (kids.length < 2) continue;
          clearRow(row);
          if (!portrait) continue;

          var cs = getComputedStyle(row);
          var box = row.getBoundingClientRect();
          var padL = parseFloat(cs.paddingLeft) || 0;
          var padR = parseFloat(cs.paddingRight) || 0;
          // Never let a fit push content past the screen edge, even if the
          // row itself is wider than the viewport.
          var left = Math.max(box.left + padL, 0);
          var right = Math.min(box.right - padR, vw);
          var available = right - left;
          if (available <= 0) continue;

          var natural = GAP_PX * (kids.length - 1);
          for (var i = 0; i < kids.length; i++) natural += kids[i].getBoundingClientRect().width;
          if (natural <= available) continue; // already fits natively

          row.style.setProperty('column-gap', GAP_PX + 'px', 'important');
          // The hint bubble is the only child carrying text: it shrinks to a
          // floor instead of scaling, so its font size never changes.
          var bubble = kids[0].querySelector && kids[0].querySelector('p') ? kids[0] : null;
          var first = bubble ? 1 : 0;
          var rest = 0;
          for (var j = first; j < kids.length; j++) rest += kids[j].getBoundingClientRect().width;
          var gaps = GAP_PX * (kids.length - 1);
          var zoom = 1;
          if (rest > 0) {
            if (bubble) {
              var floor = Math.min(
                bubble.getBoundingClientRect().width,
                Math.max(MIN_BUBBLE_PX, Math.round(available * 0.55))
              );
              bubble.style.setProperty('min-width', Math.round(floor) + 'px', 'important');
            }
            var used = bubble ? bubble.getBoundingClientRect().width : 0;
            zoom = (available - used - gaps) / rest;
            if (zoom < MIN_ZOOM) {
              // Too many options for the bubble floor: hold the buttons at
              // MIN_ZOOM and let the bubble take only what is left over.
              zoom = MIN_ZOOM;
              if (bubble) {
                bubble.style.setProperty(
                  'min-width',
                  Math.round(Math.max(MIN_BUBBLE_PX, available - gaps - zoom * rest)) + 'px',
                  'important'
                );
              }
            }
          }
          if (zoom < 1) {
            for (var k = first; k < kids.length; k++) {
              kids[k].style.setProperty('zoom', String(zoom), 'important');
            }
          }
          row.setAttribute('data-yak-action-fit', '');
        }
      } catch (e) {
        console.warn('YakBrowser: bottom action bar layout failed.', e);
      }
    }

    return update;
  })();

  /* Shared helpers for the window-fit passes (sections 5 and 6). ----------- */

  var yakWindowFits = [];
  var yakWindowObserver;
  var yakWindowSizes;
  var yakSizedWindows = [];
  var yakFittingWindows = false;
  var yakWindowFitQueued = false;
  // Current world -> screen scale (1 in landscape), owned by yakFitWorldOverlays.
  var yakWorldZoom = 1;
  var yakWindowStyle = document.createElement('style');
  yakWindowStyle.textContent =
    '[data-yak-modal-pending] { visibility: hidden !important; }\n' +
    '@media (orientation: portrait) {\n' +
    '  [data-yak-world-overlay] { zoom: var(--yak-world-zoom, 1); }\n' +
    '  [data-yak-modal-fit] { transition-property: opacity !important; }\n' +
    '  [data-yak-modal-fit].animate-modal-in { animation: none !important; }\n' +
    '}\n' +
    '@media (orientation: portrait) and (max-width: 639.98px) {\n' +
    '  /* ONLY the settings-gear button is targeted here. The "+" select-a-Yakkamon markers live in their own fixed body-level portals and are re-projected onto their dirt spots by yakFitSpotMarkers(), never by CSS. */\n' +
    '  [data-yak-battle-hud] > div.absolute.right-3.bottom-2 > :nth-child(1) {\n' +
    '    position: absolute !important; right: 0 !important; bottom: 0 !important;\n' +
    '    width: 40px !important; height: 40px !important;\n' +
    '  }\n' +
    '}';
  (document.head || document.documentElement).appendChild(yakWindowStyle);

  function yakIsWorldAnchor(node) {
    return node.classList.contains('flex') &&
      node.classList.contains('-translate-x-1/2') &&
      /px$/.test(node.style.left) && /px$/.test(node.style.top);
  }

  function yakIsWorldLayer(layer) {
    if (!layer.classList.contains('fixed') ||
        !layer.classList.contains('pointer-events-none') ||
        layer.classList.contains('inset-safe-area')) return false;
    if (yakIsWorldAnchor(layer)) return true;
    if (!layer.classList.contains('inset-0')) return false;
    for (var i = 0; i < layer.children.length; i++) {
      if (yakIsWorldAnchor(layer.children[i])) return true;
    }
    return false;
  }

  function yakFitWorldOverlays() {
    var d = document.documentElement;
    var root = document.getElementById('react-root');
    if (!root || !d.clientWidth || !d.clientHeight) return;
    var canvas = document.querySelector('canvas');
    var logicalWidth = canvas && /px$/.test(canvas.style.width)
      ? parseFloat(canvas.style.width) : window.innerWidth;
    var zoom = d.clientHeight >= d.clientWidth && logicalWidth > 0
      ? d.clientWidth / logicalWidth : 1;
    if (d.style.getPropertyValue('--yak-world-zoom') !== String(zoom)) {
      d.style.setProperty('--yak-world-zoom', String(zoom));
    }
    yakWorldZoom = zoom;
    for (var i = 0; i < root.children.length; i++) {
      var layer = root.children[i];
      if (yakIsWorldLayer(layer)) {
        if (!layer.hasAttribute('data-yak-world-overlay')) layer.setAttribute('data-yak-world-overlay', '');
        // Older fits treated world-coordinate health bars as dialogs.
        var nodes = [layer];
        for (var j = 0; j < layer.children.length; j++) nodes.push(layer.children[j]);
        for (var k = 0; k < nodes.length; k++) {
          var node = nodes[k];
          var mark = node.getAttribute('data-yak-fit') || '';
          if (mark.indexOf('s=') === 0) node.style.removeProperty('width');
          if (mark.indexOf('s=') === 0 || mark.indexOf('generic-s=') === 0) {
            node.style.removeProperty('transform');
            node.style.removeProperty('transform-origin');
          }
          node.removeAttribute('data-yak-fit');
          node.removeAttribute('data-yak-modal-fit');
          node.removeAttribute('data-yak-modal-pending');
        }
      } else {
        layer.removeAttribute('data-yak-world-overlay');
      }
      var battleHud = layer.classList.contains('inset-safe-area') &&
        layer.querySelector('div.pointer-events-auto.absolute[class*="top-1.5"].left-3');
      if (battleHud) {
        if (!layer.hasAttribute('data-yak-battle-hud')) layer.setAttribute('data-yak-battle-hud', '');
      }
      else layer.removeAttribute('data-yak-battle-hud');
    }
  }

  /* 4d. Portrait fit: the battle "+" markers ride their own dirt spots ----- */
  // The game locates each empty (player) dirt spot in WORLD coordinates —
  // `homeOf("player") - lineStep * slot`, the space the world overlay is
  // projected from — but paints it straight onto a fixed, unzoomed portal as
  // CSS left/top. Those numbers only line up while the world draws 1:1
  // (landscape). In portrait the world renders at --yak-world-zoom, so the
  // portals keep world coordinates and drift low and to the right, out over
  // the enemy line, instead of sitting on the spots that open "Choose your
  // team". Zooming the portal the same way `[data-yak-world-overlay]` is
  // zoomed carries both its anchor point and the glyph onto the spot, and the
  // game still owns left/top — nothing is written into its values.
  function yakFitSpotMarkers() {
    if (typeof document.querySelectorAll !== 'function') return;
    var want = yakWorldZoom && yakWorldZoom !== 1 ? String(yakWorldZoom) : '';
    var icons = document.querySelectorAll('img[class*="animate-spot-plus-hover"]');
    for (var i = 0; i < icons.length; i++) {
      var marker = icons[i].parentElement;
      if (!marker || !marker.classList || !marker.classList.contains('fixed')) continue;
      if ((marker.style.zoom || '') === want) continue;
      if (want) marker.style.zoom = want;
      else if (marker.style.removeProperty) marker.style.removeProperty('zoom');
    }
  }

  function yakFitWindows() {
    if (yakFittingWindows) return;
    yakFittingWindows = true;
    try {
      yakFitWorldOverlays();
      yakFitSpotMarkers();
      for (var i = yakSizedWindows.length - 1; i >= 0; i--) {
        if (!document.contains(yakSizedWindows[i])) {
          yakWindowSizes.unobserve(yakSizedWindows[i]);
          yakSizedWindows.splice(i, 1);
        }
      }
      for (var j = 0; j < yakWindowFits.length; j++) yakWindowFits[j]();
    } finally {
      // HUD and popup fits share this observer so their style writes cannot
      // trigger each other indefinitely. Later game mutations still run both.
      if (yakWindowObserver) yakWindowObserver.takeRecords();
      yakFittingWindows = false;
    }
  }

  // A list can load hundreds of icons in one frame. Their individual load
  // events do not need hundreds of complete layout passes; one pre-paint fit
  // sees all of them. DOM mutations still fit synchronously before paint.
  function yakQueueWindowFit() {
    if (yakWindowFitQueued) return;
    if (typeof window.requestAnimationFrame !== 'function') {
      yakFitWindows();
      return;
    }
    yakWindowFitQueued = true;
    window.requestAnimationFrame(function () {
      yakWindowFitQueued = false;
      yakFitWindows();
    });
  }

  function yakWatchWindows(fit) {
    yakWindowFits.push(fit);
    if (!yakWindowObserver) {
      yakWindowObserver = new MutationObserver(yakFitWindows);
      yakWindowObserver.observe(document, {
        childList: true, subtree: true, characterData: true, attributes: true,
        attributeFilter: ['class', 'style', 'data-yak-clock-tl', 'data-yak-bar-lg']
      });
      if (typeof ResizeObserver === 'function') {
        yakWindowSizes = new ResizeObserver(yakFitWindows);
      }
      window.addEventListener('resize', yakFitWindows);
      document.addEventListener('load', yakQueueWindowFit, true);
      document.addEventListener('error', yakQueueWindowFit, true);
      if (document.fonts && document.fonts.addEventListener) {
        document.fonts.addEventListener('loadingdone', yakFitWindows);
        document.fonts.addEventListener('loadingerror', yakFitWindows);
      }
    }
    yakFitWindows();
  }

  // Finish finite entrance/FLIP geometry before measuring. Opacity-only
  // fades, decorative loops and the catch card's own reveals remain intact.
  function yakSettleWindow(modal) {
    try {
      if (typeof document.getAnimations !== 'function') return;
      var list = document.getAnimations();
      for (var i = 0; i < list.length; i++) {
        var animation = list[i];
        var effect = animation.effect;
        var target = effect && effect.target;
        if (typeof CSSTransition === 'function' && animation instanceof CSSTransition) continue;
        if (animation.playState !== 'running' || animation.playbackRate <= 0 ||
            !target || !(target === modal || modal.contains(target))) continue;
        if (!isFinite(effect.getComputedTiming().endTime)) continue;
        var frames = effect.getKeyframes();
        var geometry = /^(transform|translate|scale|rotate|width|height|top|left|right|bottom|margin.*|padding.*|fontSize|lineHeight|zoom|flexBasis|gridTemplate.*|gap)$/;
        for (var k = 0; k < frames.length; k++) {
          if (Object.keys(frames[k]).some(function (key) { return geometry.test(key); })) {
            animation.finish();
            break;
          }
        }
      }
    } catch (e) {
      console.warn('[YakBrowser] Could not settle window entrance geometry:', e);
    }
  }

  function yakPrepareWindow(modal, nativeShell) {
    if (modal.hasAttribute('data-yak-caught')) return true;
    if (!modal.hasAttribute('data-yak-modal-fit')) modal.setAttribute('data-yak-modal-fit', '');
    if (yakWindowSizes && yakSizedWindows.indexOf(modal) < 0) {
      yakSizedWindows.push(modal);
      yakWindowSizes.observe(modal);
    }
    yakSettleWindow(modal);
    // Once a window has been fitted, later images/tab changes may trigger a
    // refit but must never hide the already-visible menu again.
    if (modal.hasAttribute('data-yak-fit')) {
      modal.removeAttribute('data-yak-modal-pending');
      return true;
    }
    // Force layout to request the fonts used by newly mounted text.
    modal.getBoundingClientRect();
    var loading = [];
    // Full-screen shells are laid out by CSS rather than icon dimensions.
    // Do not hide a whole menu while hundreds of icons load; fonts still
    // settle before the first paint to avoid text geometry changing later.
    if (!nativeShell) {
      var images = modal.querySelectorAll('img');
      for (var i = 0; i < images.length; i++) {
        if (!images[i].complete && images[i].loading !== 'lazy') loading.push(images[i]);
      }
    }
    var fontsLoading = document.fonts && document.fonts.status === 'loading';
    if ((!loading.length && !fontsLoading) || modal.__yakResourceTimeout) {
      if (!loading.length && !fontsLoading) modal.__yakResourceTimeout = false;
      modal.removeAttribute('data-yak-modal-pending');
      return true;
    }
    if (!modal.hasAttribute('data-yak-modal-pending')) modal.setAttribute('data-yak-modal-pending', '');
    if (modal.__yakResourceWait) return false;
    modal.__yakResourceWait = true;
    var cleanups = [];
    var done = false;
    var timer;
    function ready(timedOut) {
      if (done) return;
      done = true;
      clearTimeout(timer);
      for (var j = 0; j < cleanups.length; j++) cleanups[j]();
      modal.__yakResourceWait = false;
      if (timedOut) {
        modal.__yakResourceTimeout = true;
        console.warn('[YakBrowser] Window resources timed out; fitting the available content.');
      }
      if (document.contains(modal)) yakFitWindows();
    }
    var waits = loading.map(function (image) {
      return new Promise(function (resolve) {
        function loaded(event) {
          if (event.type === 'error') console.warn('[YakBrowser] Window image failed to load.');
          resolve();
        }
        image.addEventListener('load', loaded);
        image.addEventListener('error', loaded);
        cleanups.push(function () {
          image.removeEventListener('load', loaded);
          image.removeEventListener('error', loaded);
        });
      });
    });
    if (fontsLoading) waits.push(document.fonts.ready);
    timer = setTimeout(function () { ready(true); }, 3000);
    Promise.all(waits).then(function () { ready(false); }, function (error) {
      console.warn('[YakBrowser] Window resources failed:', error);
      ready(true);
    });
    return false;
  }

  // Centres `modal` in the viewport and scales it down to fit, wherever
  // its layout box happens to sit: the transform is cleared, the pure
  // layout rect is read, and the translate is computed from THAT rect.
  // Flex-centred backdrops put the layout box at an arbitrary (usually
  // negative) offset, so assuming the box starts at (0,0) — as the old
  // section 5c math did — dropped scaled windows at the bottom-left, half
  // off-screen (the catch/celebration modal). Idempotent: calling it on
  // every event-driven pass follows content and viewport changes.
  // Returns the applied scale (clamped to 1), or null when the
  // box cannot be measured.
  function yakPlaceScaled(modal, vw, vh) {
    try {
      modal.style.setProperty('transform-origin', '0 0', 'important');
      // Clear any transform (ours or the game's) so the rect read below is
      // the pure layout box. The final value replaces it in the same task,
      // so nothing is ever painted in between.
      modal.style.setProperty('transform', 'none', 'important');
      var r = modal.getBoundingClientRect();
      if (!r.width || !r.height) return null;
      var scale = Math.min((vw - 8) / r.width, (vh - 8) / r.height, 1);
      var tx = (vw - r.width * scale) / 2 - r.left;
      var ty = (vh - r.height * scale) / 2 - r.top;
      modal.style.setProperty(
        'transform',
        'translate(' + tx.toFixed(1) + 'px,' + ty.toFixed(1) + 'px) scale(' + scale.toFixed(4) + ')',
        'important'
      );
      return scale;
    } catch (e) {
      return null;
    }
  }

  // Fit the HUD and every popup in the same pre-paint mutation delivery.
  yakWatchWindows(yakFitBottomBar);
  yakWatchWindows(yakFitActionRow);

  /* 5. Portrait-native windows: stack columns, reveal the hidden pane ------- */
  // These windows are two-column layouts designed for landscape widths. Below
  // the game's `sm` breakpoint (640 CSS px) the right-hand detail/action
  // column is `hidden ... sm:flex` or `hidden ... wide:flex` — gone — and what remains is a
  // narrow list floating over the map. Full-screen shells are rechecked as
  // React swaps their contents, so tab changes retain the portrait layout.
  // A full-screen shell's header row hides its secondary action entries
  // (the Codex button, "N of M discovered") the same way, because the whole
  // cluster is gated behind `sm:`; those are revealed alongside the columns.
  // Other modals use the following measured fallback:
  //
  //   a) re-flow the window the way the game would if it had been built for
  //      phones: stack the two columns vertically and reveal the hidden
  //      detail pane. Everything then renders at the game's own 100% size —
  //      no scaling, native touch targets, native text — using the full
  //      portrait height. Long stacks scroll inside the window instead of
  //      clipping (overflow-x stays hidden so nothing spills sideways).
  //   b) measure: if even the stacked layout overflows the portrait width,
  //      revert and use the old fallback — lay the window out at the game's
  //      own 640 px design width (where both columns render at natural size)
  //      and scale it into the viewport with a transform. Transforms keep
  //      hit-testing aligned, so every button stays exactly where it looks.
  //      Placement is computed from the window's real layout rect (see the
  //      shared yakPlaceScaled helper) and re-applied on every pass: the
  //      old math assumed the layout box started at (0,0), but flex-centred
  //      backdrops (e.g. the catch/"joined your team" celebration modal)
  //      place it at a negative offset, which dropped scaled windows at the
  //      bottom-left, half off-screen. Entrance geometry and resources are
  //      settled before the first visible fit, not by a later timer.
  //
  // Small dialogs (Welcome Back, confirmations) measure within the viewport
  // and are left untouched.
  (function () {
    var FIT_ATTR = 'data-yak-fit';
    var DESIGN_W = 640; // the game's sm breakpoint: both columns, natural size
    var FIT_MARGIN = 4; // px of slack before a window counts as overflowing
    var TRADE_OVERVIEW = '[data-yak-portrait-shell] div.flex.min-h-0.flex-1.overflow-y-auto' +
      ':has(> div.flex.min-w-0.flex-1.flex-col + div.w-28.shrink-0)';
    var TRADE_ROW = '[data-yak-portrait-shell] [class~="lg:w-176"] div.flex.min-h-11[class~="border-b"]' +
      ':has(> button.flex.min-w-0.flex-1 + span.flex.shrink-0)';
    var CUP_COLUMNS = '[data-yak-portrait-shell] [class~="max-w-5xl"] div.flex.min-h-0.w-full.flex-1' +
      ':has(> div.w-52.shrink-0 + div.flex.min-w-0.flex-1)';
    var CUP_TABS = '[data-yak-portrait-shell] [class~="max-w-5xl"] div.flex.w-full.justify-between' +
      ':has(+ div.flex.min-h-0.w-full.flex-1 > div.w-52.shrink-0 + div.flex.min-w-0.flex-1)';
    var SQUAD_TASK_ART = '[data-yak-portrait-columns] > :nth-child(2) div.relative.min-w-0.flex-1' +
      ' > div.absolute.inset-0.flex.items-end:has(> span.absolute[class~="bottom-2"] > span.inline-flex.rounded-full)';
    var TAMING_MODAL = 'div.animate-modal-in:has(div.bg-paper > div.relative.flex.h-60' +
      ' > div.flex.min-h-0.flex-1.gap-3 > div[class~="w-[38%]"])';
    var TAMING_BODY = TAMING_MODAL + ' div.bg-paper > div.relative.flex.h-60';
    var TAMING_PANES = TAMING_BODY + ' > div.flex.min-h-0.flex-1.gap-3';
    var TAMING_FOOTER = TAMING_MODAL + ' div.bg-paper > div.relative.shrink-0.h-10';
    // Trainer Centre's contest/events column is a fixed 208px beside the
    // Special catches feed, leaving that feed 36px wide in portrait. The row
    // also carries its own padding (`px-4.5 pt-1`), which no other two-pane
    // row in the app has, so the selector stays unique.
    var TRAINER_COLUMNS = '[data-yak-portrait-shell] div.flex.min-h-0.flex-1.gap-4' +
      '[class~="px-4.5"][class~="pt-1"]' +
      ':has(> [class~="w-52"][class~="shrink-0"] + [class~="min-w-0"][class~="flex-1"])';
    // The cup reward strip keeps its label and a fixed-width reward group on
    // one line: at 210px the group needs 186px and the amount chip runs past
    // the card's rounded edge. Matched only inside the cup panel (`max-w-5xl`)
    // and only when the second child is the `shrink-0` reward group, so the
    // Trade offer rows (button + span) and the PvP list are unaffected.
    var REWARD_STRIP = '[data-yak-portrait-shell] [class~="max-w-5xl"]' +
      ' div.min-w-0.flex-1.items-center:has(> span.flex-1 + span.flex.shrink-0)';

    var style = document.createElement('style');
    style.textContent = [
      // The control is created only for a squad card. Outside narrow portrait
      // it stays dormant and the game's own landscape layout is untouched.
      '[data-yak-squad-expand-button] { display: none !important; }',
      '@media (orientation: portrait) and (max-width: 639.98px) {',
      '  [data-yak-portrait-shell] div.grid.shrink-0[class*="grid-cols-"] {',
      '    grid-template-columns: minmax(0, 1fr) auto !important;',
      '  }',
      '  [data-yak-portrait-shell] div.grid.shrink-0[class*="grid-cols-"] > div.min-w-0.justify-center {',
      '    grid-row: 2 !important; grid-column: 1 / -1 !important;',
      '    justify-content: flex-start !important; overflow: visible !important;',
      '    max-width: 100% !important; padding: 0 !important;',
      '  }',
      '  [data-yak-portrait-shell] div.grid.shrink-0[class*="grid-cols-"] > div.min-w-0.justify-center > div {',
      '    width: 100% !important; max-width: 100% !important;',
      '  }',
      '  [data-yak-portrait-shell] div.grid.shrink-0[class*="grid-cols-"] > div.min-w-0.justify-center > div > div {',
      '    width: 100% !important; max-width: 100% !important; height: auto !important;',
      '    min-height: 36px; flex-wrap: wrap !important; gap: 4px !important; padding: 4px !important;',
      '  }',
      '  [data-yak-portrait-shell] div.grid.shrink-0[class*="grid-cols-"] > div.min-w-0.justify-center button {',
      '    flex: 1 1 auto !important;',
      '  }',
      '  [data-yak-portrait-shell] div.grid.shrink-0[class*="grid-cols-"] > div.justify-self-end {',
      '    grid-column: 2 !important; grid-row: 1 !important;',
      '  }',
      // The header's right-hand action cluster gates its secondary entries
      // behind the game's own 640px `sm` breakpoint, so at our portrait
      // width they are `display: none` — the Codex button ("31 of 39
      // discovered", title "Open the Codex") is simply gone. Landscape
      // phones (~832px) show it, so reveal it here. The cluster is the
      // grid's `auto` column and grows leftward into the `minmax(0,1fr)`
      // spacer, which the invisible back button does not fill; the tab
      // strip is a separate row and is untouched. `~=` (whole class word)
      // rather than `*=` so a `max-sm:block` variant is never matched.
      '  [data-yak-portrait-shell] div.grid.shrink-0[class*="grid-cols-"] > div.justify-self-end > :is([class~="sm:block"], [class~="wide:block"]) {',
      '    display: block !important;',
      '  }',
      '  [data-yak-portrait-shell] div.grid.shrink-0[class*="grid-cols-"] > div.justify-self-end > :is([class~="sm:flex"], [class~="wide:flex"]) {',
      '    display: flex !important;',
      '  }',
      '  [data-yak-portrait-columns] {',
      '    flex-direction: column !important; gap: 8px !important; min-height: 0 !important;',
      '  }',
      // The list pane used to be capped at 36% of the stacked height, which
      // left the card list only ~155px tall — three or four rows of Yakkamon
      // — while the detail card took the other 64%. The list is what the
      // screen is for, so it gets the majority: at 58% the list scrolls
      // ~299px and the detail card drops 352px -> 244px, which still leaves
      // its body ~144px of scrolling content.
      '  [data-yak-portrait-columns] > :first-child {',
      '    width: 100% !important; max-height: 58% !important;',
      '    min-height: 0 !important; flex: 0 1 58% !important;',
      '  }',
      '  [data-yak-portrait-columns] > :nth-child(2) {',
      '    display: flex !important; min-height: 0 !important;',
      '    flex: 1 1 0 !important; overflow-y: auto !important;',
      '  }',
      // Expand the selected squad card into the same space that previously
      // held both panes. Keep the tabs above it and the card's own scroller
      // and footer intact; collapsing restores the original split.
      '  [data-yak-squad-expanded] > :first-child { display: none !important; }',
      '  [data-yak-squad-expanded] > :nth-child(2) { width: 100% !important; flex: 1 1 0 !important; min-height: 0 !important; }',
      '  [data-yak-squad-expanded] > :nth-child(2) > [class~="lg:w-132"] { max-height: none !important; margin-right: 0 !important; }',
      '  [data-yak-squad-expanded] > :nth-child(2) div.grid.grid-cols-6 > [class~="col-span-3"] { grid-column: span 6 / span 6 !important; }',
      '  [data-yak-squad-expand-card] > div.bg-paper.flex.flex-col > div.relative.shrink-0.h-12 > div.absolute.inset-0.flex {',
      '    padding-left: 48px !important; padding-right: 48px !important;',
      '  }',
      '  [data-yak-squad-expand-card] > div.bg-paper.flex.flex-col > div.relative.shrink-0.h-12 > div.absolute.inset-0.flex > span.flex {',
      '    min-width: 0 !important; max-width: 100% !important;',
      '  }',
      '  [data-yak-squad-expand-card] > div.bg-paper.flex.flex-col > div.relative.shrink-0.h-12 span[data-diag-mask] {',
      '    min-width: 0 !important; overflow: hidden !important; padding: 4px 10px !important;',
      '  }',
      '  [data-yak-squad-expand-button] {',
      '    display: block !important; position: absolute !important; z-index: 20 !important;',
      '    top: 4px !important; right: 4px !important; width: 40px !important; height: 40px !important;',
      '    padding: 0 !important; border: 0 !important; background: transparent !important; cursor: pointer;',
      '    touch-action: manipulation; line-height: 0;',
      '  }',
      '  [data-yak-squad-expand-button] > img { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; }',
      '  [data-yak-squad-expand-button] > svg { position: absolute; inset: 9px; width: 22px; height: 22px; pointer-events: none; }',
      '  [data-yak-squad-expand-button] [data-yak-collapse-icon],',
      '  [data-yak-squad-expand-button][aria-expanded="true"] [data-yak-expand-icon] { display: none; }',
      '  [data-yak-squad-expand-button][aria-expanded="true"] [data-yak-collapse-icon] { display: block; }',
      '  [data-yak-squad-expand-button]:active { transform: translateY(1px); }',
      '  [data-yak-squad-expand-button]:focus-visible { outline: 2px solid #111; outline-offset: 2px; border-radius: 50%; }',
      // The new Squad header includes a Tag row and grows with its contents.
      // Reserve the same corner for our control without clipping that row.
      '  [data-yak-squad-expand-card] > div.bg-paper.flex.flex-col > div.relative.shrink-0.min-h-12 > div.relative.flex {',
      '    padding-left: 48px !important; padding-right: 48px !important;',
      '  }',
      // Tags is a nested fixed dialog, not a root-level modal. Keep its panel
      // clear of the shell sidebar and let its input and tag grid reflow.
      '  [data-yak-tag-backdrop] { padding-left: var(--yak-tag-left) !important; }',
      '  [data-yak-tag-dialog] div.flex.items-center.gap-3:has(input[maxlength="12"]) { flex-wrap: wrap !important; gap: 8px !important; }',
      '  [data-yak-tag-dialog] div.flex.items-center.gap-3 > div.w-52 { width: 100% !important; min-width: 0 !important; }',
      '  [data-yak-tag-dialog] ul.grid { grid-template-columns: repeat(auto-fit, minmax(100px, 1fr)) !important; }',
      '  [data-yak-tag-dialog] ul.grid li > button > span.inline-flex { flex-shrink: 1 !important; }',
      // Task badges in the squad card use a fixed 16px height even when
      // a label such as "Growing ember crops" wraps in the narrow art pane.
      // Let the badge grow and reserve space below the sprite for it.
      '  ' + SQUAD_TASK_ART + ' { padding-bottom: 52px !important; }',
      '  ' + SQUAD_TASK_ART + ' > span.absolute[class~="bottom-2"] { right: 4px !important; }',
      '  ' + SQUAD_TASK_ART + ' > span.absolute[class~="bottom-2"] > span.inline-flex.rounded-full {',
      '    height: auto !important; min-height: 16px !important; max-width: 100% !important;',
      '    padding: 3px 4px !important; line-height: 1.15 !important;',
      '    text-align: center !important; justify-content: center !important; overflow-wrap: anywhere !important;',
      '  }',
      // The detail card's action footer pins every action button at
      // `min-w-24` (96px) inside a `shrink-0` row, so three buttons plus
      // their gaps need 304px inside a 284px panel and `Release` and
      // `Replace` hang off both edges. The action row is the only child of
      // the footer's `inset-0` overlay — the market footer has two children
      // — so `:only-child` confines this to the card detail footer and
      // leaves Trade's Sell/Buy row at its own sizes. The row then fills the
      // panel and the buttons split it evenly. Horizontal padding is dropped
      // only here because these labels are centred, and because with
      // `flex-basis: 0` a border-box item clamps to its own padding: the
      // unwrapped first button would otherwise start 24px narrower than the
      // two beside it and the widths would come out unequal (73/97/97).
      '  [data-yak-portrait-columns] > :nth-child(2) div[class~="h-13"] > div[class~="absolute"][class~="inset-0"] > div[class~="flex"]:only-child {',
      '    width: 100% !important; padding-left: 6px !important; padding-right: 6px !important;',
      '  }',
      '  [data-yak-portrait-columns] > :nth-child(2) div[class~="h-13"] > div[class~="absolute"][class~="inset-0"] > div[class~="flex"]:only-child > * {',
      '    flex: 1 1 0 !important; min-width: 0 !important;',
      '  }',
      '  [data-yak-portrait-columns] > :nth-child(2) div[class~="h-13"] > div[class~="absolute"][class~="inset-0"] > div[class~="flex"]:only-child button {',
      '    flex: 1 1 0 !important; min-width: 0 !important;',
      '    padding-left: 0 !important; padding-right: 0 !important;',
      '  }',
      // Squad and Trade share the two-pane markup but want the opposite
      // split. Squad's list is long and is the thing to browse, so it keeps
      // the 58% above. Trade's list is short (Resources is a single ~140px
      // card) while its offers table is starved: the 58% cap left 197px of
      // dead space above a table showing only 2 of ~25 rows. `max-w-6xl`
      // identifies the Trade wrapper (Squad/Quests/Battles are `max-w-4xl`),
      // so here the list only sizes to its content under a 34% ceiling and
      // the detail pane takes the rest. The site also caps the detail card
      // at `max-h-88` (352px), which would waste the reclaimed space, so
      // that cap is lifted only inside this Trade pane.
      '  [data-yak-portrait-columns][class~="max-w-6xl"] > :first-child {',
      '    max-height: 34% !important; flex: 0 1 auto !important;',
      '  }',
      '  [data-yak-portrait-columns][class~="max-w-6xl"] > :nth-child(2) > [class*="max-h-88"] {',
      '    max-height: none !important;',
      '  }',
      // The offers table is a 5-column grid squeezed into a 260px card with
      // an 8px gap: the fixed `5.5rem` (88px) SELECT column eats a third of
      // the table while its content is ~22px, leaving AMOUNT 21px for text
      // needing 37px and TOTAL 27px for values needing 43px. The cells are
      // `overflow-x: visible`, so the text spills into its neighbours and
      // runs together. Give SELECT 2.5rem (its checkbox fits in 40px),
      // halve the gap, and let the four real columns share the remainder by
      // content weight — header and data rows share this class, so both
      // re-grid together and their column edges stay aligned (verified:
      // zero visible overlaps, all five edges delta 0px).
      '  [data-yak-portrait-columns][class~="max-w-6xl"] [class*="grid-cols-"][class*="5.5rem"] {',
      '    grid-template-columns: minmax(0,1.5fr) minmax(0,1fr) minmax(0,1fr) minmax(0,1.3fr) minmax(0,2.5rem) !important;',
      '    column-gap: 4px !important;',
      '  }',
      // The Yakkamon card grid hard-codes `grid-cols-4`, which inside the
      // 244px portrait content column renders 52px-wide cards: the price
      // row ("From 30,485.00" measures ~100px) overflows the 37px content
      // box and collides with the neighbouring card's labels. Decide the
      // column count from the space actually available instead: auto-fill
      // with a 110px floor (longest price row plus card padding) gives
      // 2 columns of 113px at a 360px viewport, 3 at ~460px, and so on —
      // verified on device: zero text overlaps, cards 53px -> 113px, and
      // the site's own `overflow-y-auto` parent scrolls the extra rows.
      // This is the only grid in the app carrying the
      // `min-[800px]:grid-cols-5` variant (checked on every tab), so the
      // selector needs no further scoping; landscape keeps the native
      // 5-column layout because this rule lives in the portrait block.
      '  [class*="grid-cols-4"][class*="min-[800px]:grid-cols-5"] {',
      '    grid-template-columns: repeat(auto-fill, minmax(110px, 1fr)) !important;',
      '  }',
      // The Yakkamon "For sale" listing table hard-codes a single-line
      // 9-column grid (fixed tracks 92+56+8px plus eight 8px gaps eat the
      // whole 220px content box), so SELLER, BUILD, ATK, DEF, SPD and HP
      // collapse to 0px and their text runs over its neighbours — 275
      // visible text collisions at a 360px viewport. One line can never
      // fit: the content needs ~525px. Restructure every row into three
      // lines with five fixed tracks — seller+price+chevron, then
      // level+build, then the four stats. The header carries the same
      // class as the data rows, so both re-grid together and stay
      // aligned. Track sizes come from measured maxima over 111 live rows
      // plus the header labels: seller span 145px (avatar + longest name
      // 127), level 102px (the site's own landscape budget is 92), build
      // span 177px ("Glass Cannon" needs 101), stats 40/44/48/36px (data
      // 26/20/20/29, labels 23/26/28/22), price span 95px (max 84).
      // Every track is fixed on purpose: content-sized `auto` tracks
      // compute different widths for header and data rows and drift the
      // labels off their columns. The `:has()` reclaims widen the card
      // from 260px to 294px, and the infinite-scroll skeleton rows carry
      // this same class, so they get their 25px height back. Verified on
      // device: zero overlaps across all 111 rows (top and bottom of the
      // list), header/data templates identical, no horizontal overflow,
      // last row reachable; the Offers and Sold tables carry no
      // `5.75rem`+`0.55fr` signature and are untouched.
      '  [class*="5.75rem"][class*="0.55fr"] {',
      '    grid-template-columns: 102px 40px 44px 48px 36px !important;',
      '    grid-template-rows: auto auto auto !important;',
      '    gap: 3px !important;',
      '    height: auto !important;',
      '    padding-left: 6px !important;',
      '    padding-right: 6px !important;',
      '  }',
      '  [class*="5.75rem"][class*="0.55fr"] > :nth-child(1) { grid-area: 1 / 1 / 2 / 3 !important; }',
      '  [class*="5.75rem"][class*="0.55fr"] > :nth-child(8) { grid-area: 1 / 3 / 2 / 5 !important; }',
      '  [class*="5.75rem"][class*="0.55fr"] > :nth-child(9) { grid-area: 1 / 5 / 2 / 6 !important; justify-self: end !important; }',
      '  [class*="5.75rem"][class*="0.55fr"] > :nth-child(2) { grid-area: 2 / 1 / 3 / 2 !important; }',
      '  [class*="5.75rem"][class*="0.55fr"] > :nth-child(3) { grid-area: 2 / 2 / 3 / 6 !important; }',
      '  [class*="5.75rem"][class*="0.55fr"] > :nth-child(4) { grid-area: 3 / 2 / 4 / 3 !important; }',
      '  [class*="5.75rem"][class*="0.55fr"] > :nth-child(5) { grid-area: 3 / 3 / 4 / 4 !important; }',
      '  [class*="5.75rem"][class*="0.55fr"] > :nth-child(6) { grid-area: 3 / 4 / 4 / 5 !important; }',
      '  [class*="5.75rem"][class*="0.55fr"] > :nth-child(7) { grid-area: 3 / 5 / 4 / 6 !important; }',
      '  [class~="pl-3"]:has([class*="5.75rem"][class*="0.55fr"]) { padding-left: 0 !important; }',
      '  [class~="mr-3"]:has([class*="5.75rem"][class*="0.55fr"]) { margin-right: 0 !important; }',
      '  [class~="ml-1.5"]:has([class*="5.75rem"][class*="0.55fr"]) { margin-left: 0 !important; }',
      '  [class*="pr-[max(1.5rem"]:has([class*="5.75rem"][class*="0.55fr"]) { padding-right: 8px !important; }',
      '  [class~="max-h-88"]:has([class*="5.75rem"][class*="0.55fr"]) { max-height: none !important; }',
      '  .animate-skeleton-in > [class*="5.75rem"][class*="0.55fr"] { min-height: 25px !important; }',
      // The Yakkamon trade overview places growth/stats and seller details
      // side by side inside the card's already narrow content area. The
      // 112px seller column leaves ~60px for the stats, so labels and badges
      // overlap. Stack these specific panes, wrap the growth badges, and
      // give the card more height when available. Its existing scroller
      // handles shorter screens and longer content; the footer stays fixed.
      '  ' + TRADE_OVERVIEW + ' { flex-direction: column !important; gap: 8px !important; }',
      '  ' + TRADE_OVERVIEW + ' > :first-child { flex: 0 0 auto !important; }',
      '  ' + TRADE_OVERVIEW + ' > div.w-28 { width: 100% !important; flex: 0 0 auto !important; }',
      '  ' + TRADE_OVERVIEW + ' > :first-child > :first-child { flex-wrap: wrap !important; }',
      '  ' + TRADE_OVERVIEW + ' > :first-child > :first-child > .ml-auto {',
      '    margin-left: 0 !important; flex-wrap: wrap !important;',
      '  }',
      '  [data-yak-portrait-shell] [class~="max-h-88"]:has(',
      '    div.flex.min-h-0.flex-1.overflow-y-auto > div.flex.min-w-0.flex-1.flex-col + div.w-28.shrink-0',
      '  ) { max-height: 28rem !important; }',
      // The level badge shares the small portrait art column's top row with
      // the type pill and covers its label. Put it just below the pill in
      // every tab, not just Overview.
      '  [data-yak-portrait-shell] div.bg-paper div.relative.flex.shrink-0.overflow-hidden[class~="w-1/4"]',
      '    > div.grid.absolute[class~="top-1"][class~="right-1"] { top: 26px !important; }',
      // My trades rows reserve a fixed-width action beside a description
      // whose price spans cannot shrink. Give the description a full row,
      // let it wrap between price spans, and put the action below it. The
      // surrounding list remains the game's own vertical scroller.
      '  ' + TRADE_ROW + ' { flex-wrap: wrap !important; gap: 4px 10px !important; padding: 8px 12px !important; }',
      '  ' + TRADE_ROW + ' > button.flex.min-w-0.flex-1 { flex: 1 1 100% !important; }',
      '  ' + TRADE_ROW + ' > span.flex.shrink-0 { margin-left: auto !important; }',
      '  ' + TRADE_ROW + ' > button > span.flex.min-w-0.flex-1.flex-col > span.flex.items-center[class~="text-body-xs"] {',
      '    max-width: 100% !important; flex-wrap: wrap !important; overflow-wrap: anywhere !important;',
      '  }',
      '  [data-yak-battle-columns] { flex-direction: column !important; overflow-y: auto !important; }',
      '  [data-yak-battle-columns] > div { width: 100% !important; flex: 0 0 auto !important; }',
      '  [data-yak-pvp-columns] {',
      '    flex-direction: column !important; gap: 8px !important;',
      '    height: 100% !important; min-height: 0 !important; overflow: hidden !important;',
      '  }',
      '  [data-yak-pvp-columns] > :first-child {',
      '    width: 100% !important; min-height: 0 !important;',
      '    max-height: 45% !important; flex: 0 1 45% !important;',
      '  }',
      '  [data-yak-pvp-columns] > :first-child > :not(.min-h-0) { flex-shrink: 0 !important; }',
      '  [data-yak-pvp-columns] > :first-child div.flex.items-center.justify-between { flex-wrap: wrap !important; }',
      '  [data-yak-pvp-columns] > :nth-child(2) {',
      '    display: block !important; min-height: 0 !important;',
      '    flex: 1 1 0 !important; overflow-y: auto !important;',
      '  }',
      '  [data-yak-pvp-columns] > :only-child { max-height: 100% !important; flex: 1 1 0 !important; }',
      '  [data-yak-pvp] > div.flex.items-stretch { flex-direction: column !important; }',
      '  [data-yak-pvp] > div.grid.grid-cols-3 { grid-template-columns: minmax(0, 1fr) !important; }',
      // Cup pages have a w-52 team column rather than the w-62 PvP list
      // above. Stack it over the rewards, retaining each pane's own scroll
      // area on shorter screens. The two tab strips also need separate rows.
      '  ' + CUP_COLUMNS + ' { flex-direction: column !important; gap: 8px !important; }',
      '  ' + CUP_COLUMNS + ' > div.w-52 { width: 100% !important; max-height: 42% !important; flex: 0 1 auto !important; }',
      '  ' + CUP_COLUMNS + ' > div.flex.min-w-0.flex-1 { width: 100% !important; flex: 1 1 0 !important; min-height: 0 !important; }',
      '  ' + CUP_TABS + ' { flex-direction: column !important; gap: 0 !important; padding-right: 0 !important; }',
      // The reward strip packs a fixed-width label group plus a `shrink-0`
      // row of reward icons into a 210px content box: the group alone needs
      // 186px, so the amount chip runs under the card's rounded edge. Let the
      // row wrap instead — the group then drops to its own line only when the
      // two cannot share one, and wider portraits keep the single-line look.
      '  ' + REWARD_STRIP + ' { flex-wrap: wrap !important; row-gap: 2px !important; }',
      // Trainer Centre stacks its contest/events column over the Special
      // catches feed. The row becomes the scroller so neither column is
      // clipped by the clipboard body's `overflow-hidden`.
      '  ' + TRAINER_COLUMNS + ' {',
      '    flex-direction: column !important; align-items: stretch !important; overflow-y: auto !important;',
      '  }',
      '  ' + TRAINER_COLUMNS + ' > [class~="w-52"] { width: 100% !important; flex: 0 0 auto !important; }',
      '  ' + TRAINER_COLUMNS + ' > [class~="min-w-0"] { width: 100% !important; flex: 0 0 auto !important; }',
      '  [data-yak-card-tabs] { height: 76px !important; }',
      '  [data-yak-card-tabs] > div.absolute.inset-0 > div.flex.w-full {',
      '    flex-direction: column !important; align-items: flex-start !important; gap: 0 !important;',
      '  }',
      '  [data-yak-card-tabs] > div.absolute.inset-0 > div.flex.w-full > div {',
      '    max-width: 100% !important; flex-shrink: 1 !important;',
      '    justify-content: flex-start !important;',
      '  }',
      // Only the tab strip should scroll. Applying overflow to the title
      // clips the outline of its SVG text at the edges of its layout box.
      '  [data-yak-card-tabs] > div.absolute.inset-0 > div.flex.w-full > div:first-child {',
      '    overflow: visible !important;',
      '  }',
      '  [data-yak-card-tabs] > div.absolute.inset-0 > div.flex.w-full > div:last-child {',
      '    overflow-x: auto !important;',
      '  }',
      '  [data-yak-card-footer], [data-yak-market-footer] { height: 84px !important; }',
      '  [data-yak-card-footer] > div.absolute.inset-0,',
      '  [data-yak-market-footer] > div.absolute.inset-0 {',
      '    flex-direction: column !important; justify-content: center !important;',
      '    gap: 4px !important; padding: 4px 8px !important;',
      '  }',
      '  [data-yak-market-footer] > div.absolute.inset-0 > div:first-child {',
      '    width: 100% !important; flex: 0 0 auto !important;',
      '    justify-content: center !important; margin: 0 !important;',
      '  }',
      '  [data-yak-market-footer] input.w-16 { min-width: 64px !important; }',
      // The wild-Yakkamon feeding dialog was designed for two wide columns:
      // in portrait its cost, description, button and tame-chance label
      // overlap or clip. Stack the art above the feeding choices, and wrap
      // rows when they cannot fit. Keep the footer fixed while the body
      // scrolls on short screens; no game action or value is changed.
      '  ' + TAMING_MODAL + ' { max-height: calc(100vh - 48px) !important; }',
      '  ' + TAMING_MODAL + ' > div.relative.isolate, ' + TAMING_MODAL + ' div.bg-paper {',
      '    max-height: calc(100vh - 48px) !important;',
      '  }',
      '  ' + TAMING_BODY + ' {',
      '    height: auto !important; min-height: 0 !important; flex: 0 1 auto !important; overflow-y: auto !important;',
      '  }',
      '  ' + TAMING_PANES + ' { flex-direction: column !important; flex: 0 0 auto !important; gap: 8px !important; }',
      '  ' + TAMING_PANES + ' > div[class~="w-[38%]"] { width: 100% !important; height: 150px !important; flex: 0 0 150px !important; }',
      '  ' + TAMING_PANES + ' > div.flex.min-w-0.flex-1.flex-col { width: 100% !important; flex: 0 0 auto !important; }',
      '  ' + TAMING_PANES + ' ul > li { min-height: 56px !important; flex: 0 0 auto !important; }',
      '  ' + TAMING_PANES + ' ul > li > div.flex { min-height: 50px !important; flex-wrap: wrap !important; gap: 4px 8px !important; padding: 6px 0 !important; }',
      '  ' + TAMING_PANES + ' ul > li > div.flex > span.flex.min-w-0.flex-1.flex-col { min-width: 100px !important; }',
      '  ' + TAMING_PANES + ' ul > li > div.flex > button { margin-left: auto !important; }',
      '  ' + TAMING_FOOTER + ' { height: 76px !important; }',
      '  ' + TAMING_FOOTER + ' > div.absolute.inset-0.flex {',
      '    display: grid !important; grid-template-columns: minmax(0, 1fr) auto !important;',
      '    grid-template-rows: auto auto !important; gap: 4px !important; padding: 6px 8px !important;',
      '  }',
      '  ' + TAMING_FOOTER + ' > div.absolute.inset-0.flex > span.ml-auto { grid-column: 1 / -1 !important; grid-row: 1 !important; margin: 0 !important; }',
      '  ' + TAMING_FOOTER + ' > div.absolute.inset-0.flex > span.ml-auto > span.flex { flex-wrap: wrap !important; gap: 2px 8px !important; }',
      '  ' + TAMING_FOOTER + ' > div.absolute.inset-0.flex > button { grid-column: 1 !important; grid-row: 2 !important; justify-self: start !important; }',
      '  ' + TAMING_FOOTER + ' > div.absolute.inset-0.flex > div { grid-column: 2 !important; grid-row: 2 !important; }',
      '}',
      '@media (orientation: portrait) and (max-width: 359px) {',
      '  [data-yak-battle-columns] div.bg-paper.rounded-full.min-h-12 {',
      '    flex-wrap: wrap !important; border-radius: 1rem !important; padding: 8px !important;',
      '  }',
      '}'
    ].join('\n');
    (document.head || document.documentElement).appendChild(style);

    function fitSquadExpand(wrapper) {
      var children = wrapper.children;
      var squad = children.length === 2 && children[0].classList.contains('w-[32%]') &&
        (children[1].classList.contains('wide:flex') || children[1].classList.contains('sm:flex'));
      var card = squad && children[1].querySelector('div[class~="lg:w-132"]');
      var header = card && card.querySelector('div.bg-paper.flex.flex-col > div.relative.shrink-0:is(.h-12, .min-h-12)');
      if (!header) {
        if (wrapper.__yakSquadExpand) {
          wrapper.removeAttribute('data-yak-squad-expanded');
          var oldButtons = wrapper.querySelectorAll('[data-yak-squad-expand-button]');
          for (var i = 0; i < oldButtons.length; i++) oldButtons[i].remove();
          wrapper.__yakSquadExpand = false;
        }
        return;
      }
      wrapper.__yakSquadExpand = true;
      if (!card.hasAttribute('data-yak-squad-expand-card')) card.setAttribute('data-yak-squad-expand-card', '');
      var button = card.querySelector('[data-yak-squad-expand-button]');
      if (!button) {
        button = document.createElement('button');
        button.type = 'button';
        button.setAttribute('data-yak-squad-expand-button', '');
        // Use the site's own blue round button, with outlined arrows like the
        // game's other icons. These are static assets, not game actions.
        function glyph(attr, path) {
          return '<svg ' + attr + ' viewBox="0 0 24 24" aria-hidden="true">' +
            '<path d="' + path + '" fill="none" stroke="#000" stroke-width="4.5" stroke-linecap="round" stroke-linejoin="round"/>' +
            '<path d="' + path + '" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>' +
            '</svg>';
        }
        button.innerHTML = '<img src="/images/ui/buttons/blue_round_button.svg" alt="">' +
          glyph('data-yak-expand-icon', 'M4 10V4h6M4 4l6 6M20 14v6h-6m6 0-6-6') +
          glyph('data-yak-collapse-icon', 'M10 4v6H4m6 0L4 4M14 20v-6h6m-6 0 6 6');
        button.addEventListener('click', function (event) {
          event.stopPropagation();
          if (wrapper.hasAttribute('data-yak-squad-expanded')) wrapper.removeAttribute('data-yak-squad-expanded');
          else wrapper.setAttribute('data-yak-squad-expanded', '');
          syncSquadExpandButton(button, wrapper);
        });
        card.appendChild(button);
      }
      syncSquadExpandButton(button, wrapper);
    }

    function syncSquadExpandButton(button, wrapper) {
      var expanded = wrapper.hasAttribute('data-yak-squad-expanded');
      var label = expanded ? 'Collapse Yakkamon details' : 'Expand Yakkamon details';
      if (button.getAttribute('aria-expanded') !== String(expanded)) button.setAttribute('aria-expanded', String(expanded));
      if (button.getAttribute('aria-label') !== label) button.setAttribute('aria-label', label);
      if (button.title !== label) button.title = label;
    }

    function fitPortraitShell(modal) {
      var wrappers = modal.querySelectorAll('[class*="max-w-4xl"], [class*="max-w-6xl"]');
      for (var i = 0; i < wrappers.length; i++) {
        var wrapper = wrappers[i];
        var children = wrapper.children;
        // The game uses both breakpoints for otherwise identical two-pane
        // shells (Feeder uses wide:flex). Match whole class names only.
        if (children.length === 2 && (children[1].classList.contains('sm:flex') ||
            children[1].classList.contains('wide:flex'))) {
          wrapper.setAttribute('data-yak-portrait-columns', '');
        } else {
          wrapper.removeAttribute('data-yak-portrait-columns');
        }
        fitSquadExpand(wrapper);
        if (children.length === 2 && children[0].classList.contains('w-56') &&
            children[1].classList.contains('min-w-0')) {
          wrapper.setAttribute('data-yak-battle-columns', '');
        } else {
          wrapper.removeAttribute('data-yak-battle-columns');
        }
        var pvp = wrapper.closest('[class*="max-w-5xl"]') &&
          children.length >= 1 && children.length <= 2 &&
          children[0].classList.contains('w-62') &&
          (children.length === 1 || children[1].classList.contains('min-w-0'));
        if (pvp) wrapper.setAttribute('data-yak-pvp-columns', '');
        else wrapper.removeAttribute('data-yak-pvp-columns');
      }

      fitNestedTagDialogs(modal);
      var records = modal.querySelectorAll('[class*="flex-[2]"]');
      for (var j = 0; j < records.length; j++) {
        var row = records[j].parentElement;
        var dashboard = row && row.parentElement;
        if (row && row.classList.contains('items-stretch') && dashboard &&
            dashboard.querySelector('div.grid.grid-cols-3')) {
          dashboard.setAttribute('data-yak-pvp', '');
        }
      }

      var headers = modal.querySelectorAll('div.bg-paper > div.relative.shrink-0.h-12');
      for (var h = 0; h < headers.length; h++) {
        var headerRow = headers[h].querySelector('div.flex.w-full.items-center.justify-between');
        if (headerRow && headerRow.children.length === 2 &&
            headerRow.children[1].querySelector('button')) {
          headers[h].setAttribute('data-yak-card-tabs', '');
        }
      }

      var footers = modal.querySelectorAll('div.bg-paper > div.relative.shrink-0.h-13');
      for (var f = 0; f < footers.length; f++) {
        var footerRow = footers[f].querySelector('div.absolute.inset-0.flex');
        var quantity = footerRow && footerRow.querySelector('input.w-16');
        if (quantity && quantity.getBoundingClientRect().width < 63) {
          footers[f].setAttribute('data-yak-market-footer', '');
        }
        if (footerRow && footerRow.children.length === 2 &&
            footerRow.children[1].querySelectorAll('button').length >= 2 &&
            footerRow.scrollWidth > footerRow.clientWidth + 1) {
          footers[f].setAttribute('data-yak-card-footer', '');
        }
      }
    }

    function fitNestedTagDialogs(modal) {
      var dialogs = modal.querySelectorAll('div.animate-modal-in');
      var shellColumns = modal.querySelector('[data-yak-portrait-columns]');
      if (!shellColumns) return;
      var left = Math.max(4, shellColumns.getBoundingClientRect().left);
      for (var i = 0; i < dialogs.length; i++) {
        var dialog = dialogs[i], backdrop = dialog.parentElement;
        if (!dialog.querySelector('input[maxlength="12"]') || !dialog.querySelector('ul.grid') ||
            !backdrop || !backdrop.classList.contains('fixed') || !backdrop.classList.contains('inset-0')) continue;
        dialog.setAttribute('data-yak-tag-dialog', '');
        backdrop.setAttribute('data-yak-tag-backdrop', '');
        var value = left + 'px';
        if (backdrop.style.getPropertyValue('--yak-tag-left') !== value) {
          backdrop.style.setProperty('--yak-tag-left', value);
        }
      }
    }

    // Stacks the wrapper's columns, reveals the hidden detail pane and lets
    // the window scroll internally. Refs to everything touched are kept on
    // the modal so the fallback can revert precisely (never removing styles
    // the game itself may own).
    function applyPortraitLayout(modal) {
      var wrapper = modal.querySelector('[class*="max-w-4xl"]');
      if (!wrapper) return false;
      var hidden = null;
      var cols = wrapper.children;
      for (var i = 0; i < cols.length; i++) {
        if (getComputedStyle(cols[i]).display === 'none') { hidden = cols[i]; break; }
      }
      if (!hidden) return false; // nothing hidden — nothing to re-flow
      var list = null;
      for (var j = 0; j < cols.length; j++) {
        if (cols[j] !== hidden) { list = cols[j]; break; }
      }
      hidden.style.setProperty('display', 'flex', 'important');
      wrapper.style.setProperty('flex-direction', 'column', 'important');
      if (list) list.style.setProperty('width', '100%', 'important');
      modal.style.setProperty('overflow-y', 'auto', 'important');
      modal.style.setProperty('overflow-x', 'hidden', 'important');
      modal.__yakStack = { wrapper: wrapper, hidden: hidden, list: list };
      return true;
    }

    function revertPortraitLayout(modal) {
      var s = modal.__yakStack;
      if (!s) return;
      s.wrapper.style.removeProperty('flex-direction');
      s.hidden.style.removeProperty('display');
      if (s.list) s.list.style.removeProperty('width');
      modal.style.removeProperty('overflow-y');
      modal.style.removeProperty('overflow-x');
      modal.__yakStack = null;
    }

    function fitModals() {
      try {
        var vw = document.documentElement.clientWidth || window.innerWidth;
        var vh = document.documentElement.clientHeight || window.innerHeight;
        if (!vw || !vh) return;
        if (vw >= vh) return; // portrait only
        var root = document.getElementById('react-root');
        if (!root) return;

        var layers = root.children;
        for (var i = 0; i < layers.length; i++) {
          var layer = layers[i];
          if (yakIsWorldLayer(layer)) continue;
          if (getComputedStyle(layer).position !== 'fixed') continue;
          var lr = layer.getBoundingClientRect();
          // Only full-viewport fixed layers (modal backdrops) count; the HUD
          // layer is inset by the safe area and is therefore skipped.
          if (lr.width < vw - 1 || lr.height < vh - 1) continue;

          var modals = layer.children;
          for (var k = 0; k < modals.length; k++) {
            var modal = modals[k];
            if (getComputedStyle(modal).display === 'none') continue;
            // The game's full-screen shell keeps its title in a separate
            // overlay. Scaling the shell leaves that title and the side HUD
            // behind, so reflow its current two-column content instead.
            var shell = vw < DESIGN_W &&
              modal.classList.contains('h-full') && modal.classList.contains('w-full') &&
              modal.querySelector('div.grid.shrink-0[class*="grid-cols-"]');
            if (!yakPrepareWindow(modal, !!shell)) continue;
            if (shell) {
              modal.setAttribute('data-yak-portrait-shell', '');
              fitPortraitShell(modal);
              modal.setAttribute(FIT_ATTR, 'native');
              continue;
            }
            // Already scaled by an earlier pass: re-place it from its layout
            // rect every pass (idempotent), so a claim that was computed
            // while the window was still animating in — or a later layout
            // or viewport change — self-corrects instead of sticking.
            var mark5 = modal.getAttribute(FIT_ATTR);
            if (mark5 && mark5.indexOf('s=') === 0) {
              yakPlaceScaled(modal, vw, vh);
              continue;
            }
            // React sometimes replaces the very nodes we styled (data swaps);
            // the mark would stick while our layout silently reverts — detect
            // the detached stack and run the whole flow again.
            if (modal.getAttribute(FIT_ATTR) === 'native' && modal.__yakStack &&
                !document.contains(modal.__yakStack.wrapper)) {
              modal.removeAttribute(FIT_ATTR);
            }
            if (modal.hasAttribute(FIT_ATTR)) continue;
            /* a) portrait-native: stack the columns, reveal the detail pane */
            var applied = applyPortraitLayout(modal);

            /* b) measure the natural content width -------------------------- */
            var maxRight = 0;
            var all = modal.querySelectorAll('*');
            for (var j = 0; j < all.length; j++) {
              var tag = all[j].tagName;
              if (tag === 'svg' || tag === 'canvas') continue;
              var ar = all[j].getBoundingClientRect();
              if (ar.width > 0 && ar.right > maxRight) maxRight = ar.right;
            }
            var mrect = modal.getBoundingClientRect();
            var fullBleed = (mrect.width >= vw - 1 && mrect.width <= vw + 1) ||
              (mrect.height >= vh - 1 && mrect.height <= vh + 1);
            // Content may end exactly on the screen edge — a full-bleed
            // shell's content column does — so only a real spill past the
            // viewport counts as overflow. A plain card keeps the old rule
            // and wants FIT_MARGIN of breathing room as well. The height of
            // a full-bleed shell is handled by the scroll set up in
            // applyPortraitLayout, or by the game's own scroller.
            var fits = maxRight <= vw + FIT_MARGIN && mrect.width <= vw + FIT_MARGIN;
            if (mrect.width < vw - 1) {
              fits = fits && mrect.right <= vw - FIT_MARGIN;
            }
            if (fits) {
              // Stacked windows and full-bleed mobile shells are the game's
              // own portrait layout: section 6 leaves them alone. Plain
              // cards keep the legacy 'noscale' mark so section 6 still
              // re-checks their height.
              modal.setAttribute(
                FIT_ATTR, (applied || fullBleed) ? 'native' : 'noscale'
              );
              continue;
            }

            /* c) stacked layout still overflows: revert, old fallback ------- */
            if (applied) revertPortraitLayout(modal);
            var cols = modal.querySelectorAll(
              '[class*="max-w-4xl"] > [class~="sm:flex"], ' +
              '[class*="max-w-4xl"] > [class~="wide:flex"]'
            );
            for (var c = 0; c < cols.length; c++) {
              if (getComputedStyle(cols[c]).display === 'none') {
                cols[c].style.setProperty('display', 'flex', 'important');
              }
            }
            // Lay the window out at the game's design width, then centre and
            // scale it from its REAL layout rect (yakPlaceScaled). The old
            // math assumed the box started at (0,0), but flex-centred
            // backdrops (the catch/celebration modal) place it at a negative
            // offset — the window landed bottom-left, clipped off-screen and
            // scaled against the wrong width. Placement is re-run every
            // pass, so a mid-animation claim corrects itself once settled.
            modal.style.setProperty('width', DESIGN_W + 'px', 'important');
            var scale = yakPlaceScaled(modal, vw, vh) || (vw - 8) / DESIGN_W;
            modal.setAttribute(FIT_ATTR, 's=' + scale.toFixed(3));
          }
        }
      } catch (e) {
        console.warn('[YakBrowser] Portrait window fitting failed:', e);
      }
    }

    yakWatchWindows(fitModals);
  })();

  /* 5b. Narrow-portrait polish for rows sized for the landscape canvas ----- */
  // Some windows (Dojo's challenge cards) lay content out as a horizontal
  // row sized for the game's 640px canvas — at phone widths the middle text
  // gets crushed between a fixed-size sprite and a fixed-size button (down
  // to ~50px, one word per line). These rules are scoped to the game's own
  // `sm` breakpoint (its portrait range) and only target ROW-direction
  // cards, letting the description wrap onto its own full-width line.
  // Because the rules key off the game's Tailwind utility classes, a game
  // update that renames them simply drops the polish — the layout falls
  // back to the game's own rendering, never worse than unstyled.
  (function () {
    if (document.getElementById('yak-portrait-polish')) return;
    var st = document.createElement('style');
    st.id = 'yak-portrait-polish';
    st.textContent = [
      '@media (max-width: 639.98px) {',
      '  div.flex:not([class*="flex-col"])',
      '    [class*="rounded-2xl"][class*="bg-black/30"] {',
      '    flex-wrap: wrap !important;',
      '    width: 100% !important;',
      '  }',
      '  div.flex:not([class*="flex-col"])',
      '    [class*="rounded-2xl"][class*="bg-black/30"]',
      '    > div[class*="flex-1"] {',
      '    min-width: 100% !important;',
      '  }',
      '  div.flex:not([class*="flex-col"])',
      '    [class*="rounded-2xl"][class*="bg-black/30"] > button {',
      '    margin-left: auto !important;',
      '  }',
      /* Tab strips (Squad/Shop/Quests/News headers) are sized for a 640px
         canvas: at phone widths each tab gets ~43px while "Achievements"
         needs ~63px, so the pills overlap. Title + close share the top
         row and the tab strip gets its own full-width row below. */
      '  div[class*="pr-[max(1.5rem"]',
      '    > div.flex.shrink-0.items-center.pb-3 {',
      '    flex-wrap: wrap !important;',
      '  }',
      '  div[class*="pr-[max(1.5rem"]',
      '    > div.flex.shrink-0.items-center.pb-3',
      '    > div.min-w-0.justify-center {',
      '    min-width: 100% !important;',
      '    order: 3 !important;',
      '  }',
      // note: attribute form — the token is "mr-1.5", and a `.mr-1.5`
      // class selector is a CSS parse error (dot mid-identifier).
      '  div[class*="pr-[max(1.5rem"]',
      '    > div.flex.shrink-0.items-center.pb-3',
      '    > div[class*="mr-1.5"] {',
      '    margin-left: auto !important;',
      '  }',
      '}'
    ].join('\n');
    (document.head || document.documentElement).appendChild(st);
  })();

  /* 6. Generic window safety net: any *other* window that overflows --------- */
  // Section 5 claims every window it re-flows ('native': stacked two-column
  // layouts and full-bleed mobile shells — those scroll internally and are
  // left completely alone here) or scaled ('s=...'). The game will keep
  // shipping new window shapes (events, trading, ...), so this last-resort
  // pass catches anything section 5 didn't claim: a full-viewport backdrop
  // whose visible box is taller or wider than the portrait screen gets
  // centred and scaled down to fit. Boxes that already fit are left alone.
  // One refinement: section 5's 'noscale' mark only means "width fits", so
  // plain cards with that mark are re-examined here for height overflow,
  // which section 5 never measures.
  (function () {
    var FIT_ATTR = 'data-yak-fit';
    var FIT_MARGIN = 4;

    function fitOverflowing() {
      try {
        var vw = document.documentElement.clientWidth || window.innerWidth;
        var vh = document.documentElement.clientHeight || window.innerHeight;
        if (!vw || !vh) return;
        if (vw >= vh) return; // portrait only
        var root = document.getElementById('react-root');
        if (!root) return;

        var layers = root.children;
        for (var i = 0; i < layers.length; i++) {
          var layer = layers[i];
          if (yakIsWorldLayer(layer)) continue;
          if (getComputedStyle(layer).position !== 'fixed') continue;
          var lr = layer.getBoundingClientRect();
          // Only full-viewport fixed layers (modal backdrops) count; the HUD
          // layer is inset by the safe area and is therefore skipped.
          if (lr.width < vw - 1 || lr.height < vh - 1) continue;

          var modals = layer.children;
          for (var k = 0; k < modals.length; k++) {
            var modal = modals[k];
            if (getComputedStyle(modal).display === 'none') continue;
            if (!yakPrepareWindow(modal)) continue;
            var mark = modal.getAttribute(FIT_ATTR);
            // Already scaled by an earlier pass: re-place from the layout
            // rect every pass (idempotent) so mid-animation claims and later
            // layout/viewport changes self-correct.
            if (mark && mark.indexOf('generic-s=') === 0) {
              yakPlaceScaled(modal, vw, vh);
              continue;
            }
            if (mark && mark !== 'noscale') continue; // section 5 owns it
            var mrect = modal.getBoundingClientRect();
            if (mrect.width <= vw - FIT_MARGIN && mrect.height <= vh - FIT_MARGIN) {
              if (!mark) modal.setAttribute(FIT_ATTR, 'generic-fit');
              continue;
            }

            // Scale first, then measure the pure *layout* rect and shift the
            // window into the viewport centre (yakPlaceScaled). The
            // correction step makes the result independent of where the
            // window's layout happens to sit (the game scroll-locks layers
            // around its own modals, which can offset fixed-position
            // children), so any shape ends up centred.
            var scale = yakPlaceScaled(modal, vw, vh);
            modal.setAttribute(FIT_ATTR, 'generic-s=' + (scale || 0).toFixed(3));
          }
        }
      } catch (e) {
        console.warn('[YakBrowser] Overflow window fitting failed:', e);
      }
    }

    yakWatchWindows(fitOverflowing);
  })();
})();
