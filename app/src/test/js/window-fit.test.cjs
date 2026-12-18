const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {test} = require('node:test');

const source = fs.readFileSync(path.join(__dirname, '..', '..', 'main', 'assets', 'orientation-override.js'), 'utf8');
const hudRegistration = source.indexOf('  // Fit the HUD and every popup');
const helpers = source.slice(source.indexOf('  /* Shared helpers'),
  hudRegistration < 0 ? source.indexOf('  /* 5. Portrait-native') : hudRegistration);
const cameraStart = source.indexOf('(function () {');
const cameraSource = source.slice(cameraStart,source.indexOf('(function () {',cameraStart+1));

function tile() {
  return {
    x:0,y:0,width:0,height:80,originX:0,originY:0,depth:2,scrollFactorX:1,scrollFactorY:1,
    tileScaleX:1,tileScaleY:1,tilePositionX:0,tilePositionY:0,texture:{key:'lane'},frame:{name:0},
    setY(y) { this.y = y; return this; },
    setVisible(value) { this.visible = value; return this; },
    setPosition(x,y) { this.x = x; this.y = y; return this; },
    setSize(width,height) { this.width = width; this.height = height; return this; },
    setOrigin() { return this; },setDepth() { return this; },setScrollFactor() { return this; },
    setTileScale(x,y) { this.tileScaleX = x; this.tileScaleY = y; return this; },
    setTilePosition(x,y) { this.tilePositionX = x; this.tilePositionY = y; return this; },
    destroy() { this.destroyed = true; }
  };
}

function battleModel(window,scale) {
  const scene = {
    game:{scale},phase:'prep',order:{player:['p0','p1','p2'],enemy:['e0','e1','e2']},
    fighters:new Map(),layouts:0,hudUpdates:0,delayedCharges:[],add:{tileSprite:() => tile()},
    ground:{lane:tile(),fill:tile(),destroy() {}},designer:{layout(point) { this.anchor = point; }},
    teamCap:() => 3,lineStep:() => 96,cancelBodyDrag() {},
    cameras:{main:{centerOn() {}}},
    homeOf(side) { return {x:window.innerWidth/2+(side === 'player' ? -48 : 48),y:Math.round(window.innerHeight*.48)}; },
    placeStage(viewport,artScale) {
      this.ground.place(viewport,artScale);
      this.designer.layout({x:viewport.width/2,y:Math.round(viewport.height*.48)-24},artScale);
    },
    layout() { this.layouts++; this.placeStage({width:window.innerWidth,height:window.innerHeight},1); },
    standOf(id) {
      const side = id[0] === 'p' ? 'player' : 'enemy', home = this.homeOf(side);
      return {x:home.x+(side === 'player' ? -1 : 1)*this.lineStep()*Number(id[1]),y:home.y};
    },
    fighterOf(id) {
      if (!this.fighters.has(id)) {
        const home = this.standOf(id);
        const f = {
          home,offset:{x:0,y:0},knock:{x:0},shadow:tile(),visible:true,isDown:false,
          place(x,y) { this.body = {x,y}; },
          homePoint() { return {...this.home}; },
          centrePoint() { return this.body; },
          here() { this.place(this.home.x+this.offset.x+this.knock.x,this.home.y+this.offset.y); },
          jab(distance,impact) { this.distance = distance; impact(); },
          lunge(distance,windup,strike,impact) { this.distance = distance; impact(); }
        };
        f.here();
        this.fighters.set(id,f);
      }
      return this.fighters.get(id);
    },
    standActives() {
      this.fighters.clear();
      for (const id of [...this.order.player,...this.order.enemy]) this.fighterOf(id);
    },
    syncHud() { this.hudUpdates++; },
    presentFast(event) {
      const from = this.fighters.get(event.unitId), to = this.fighters.get(event.targetId);
      from.jab(Math.abs(to.centrePoint().x-from.centrePoint().x),event.impact);
    },
    presentCharge(event) {
      const from = this.fighters.get(event.unitId), to = this.fighters.get(event.targetId);
      this.delayedCharges.push(() => from.lunge(Math.abs(to.body.x-from.body.x),180,150,event.impact));
    },
    throwPlanFor(from,to) {
      return Math.abs(this.fighters.get(to).homePoint().x-this.fighters.get(from).homePoint().x);
    }
  };
  scene.ground.place = function (viewport,artScale) {
    const y = Math.round(viewport.height*.48)-40;
    this.lane.setPosition(0,y).setSize(viewport.width,80);
    this.fill.setSize(viewport.width,viewport.height).setTilePosition(0,-y/artScale);
  };
  return scene;
}

function camera(width = 384, height = 832, engineReady = false, topBottom = false) {
  const window = {innerWidth:width,innerHeight:height};
  const root = element();
  root.clientWidth = width; root.clientHeight = height;
  if (topBottom) root.setAttribute('data-yak-battle-tb');
  const document = {documentElement:root,head:{appendChild() {}},createElement:() => ({})};
  let settingsChanged;
  const resizes = [], warnings = [];
  const scale = {
    width:Math.max(width,460)*3,height:Math.round(height*Math.max(width,460)/width)*3,zoom:1/3,
    resize(w,h) { this.width = w; this.height = h; resizes.push([w,h]); }
  };
  class Systems {
    constructor(key) {
      this.settings = {key}; this.game = {scale};
      this.scene = battleModel(window,scale); this.scene.sys = this;
    }
    isActive() { return true; }
    start(data) {
      this.firstLayout = {width:window.innerWidth,height:window.innerHeight,rendererWidth:scale.width, data};
      return this;
    }
  }
  const phaser = {Scenes:{Systems}};
  if (engineReady) window.Phaser = phaser;
  vm.runInNewContext(cameraSource,{
    window,document,console:{warn:message => warnings.push(message)},
    MutationObserver:class { constructor(callback) { settingsChanged = callback; } observe() {} }
  });
  if (!engineReady) window.Phaser = phaser;
  return {
    window,document,scale,resizes,warnings,start:key => new Systems(key).start('scene-data'),
    toggle(value) {
      if (value) root.setAttribute('data-yak-battle-tb'); else root.removeAttribute('data-yak-battle-tb');
      settingsChanged();
    }
  };
}

test('top/bottom teams fit in two native-size rows and retain native slot order', () => {
  for (const [width,height] of [[320,568],[384,832],[412,915]]) {
    const c = camera(width,height,false,true), battle = c.start('DuelBattleScene'), scene = battle.scene;
    assert.equal(battle.firstLayout.width,width);
    assert.equal(battle.firstLayout.height,height);
    scene.layout(); scene.standActives();
    const enemies = scene.order.enemy.map(id => scene.standOf(id));
    const players = scene.order.player.map(id => scene.standOf(id));
    assert.ok(enemies[0].y < players[0].y-120);
    for (const row of [enemies,players]) {
      for (const point of row) {
        assert.ok(point.x-43 >= 8 && point.x+43 <= width-8);
        assert.ok(point.y-44 >= 100 && point.y+95 <= height-75);
        assert.equal(point.y,row[0].y);
      }
    }
    assert.deepEqual(players.map(p => p.x),enemies.map(p => p.x).reverse());
    const bottomLane = scene.ground.__yakBottomLane;
    assert.ok(bottomLane.visible);
    assert.equal(bottomLane.y-scene.ground.lane.y,players[0].y-enemies[0].y);
    assert.equal(scene.ground.fill.height,height);
    scene.ground.destroy();
    assert.equal(bottomLane.destroyed,true);
  }
});

test('formation changes apply live only in preparation, remain deferred during combat, and do not affect landscape', () => {
  const c = camera(), battle = c.start('DuelBattleScene'), scene = battle.scene;
  const lineup = [...scene.order.player];
  c.toggle(true);
  assert.equal(c.window.innerWidth,384);
  assert.ok(scene.homeOf('enemy').y < scene.homeOf('player').y);
  assert.equal(scene.layouts,1);
  const bottomLane = scene.ground.__yakBottomLane;
  c.toggle(false);
  assert.equal(c.window.innerWidth,640);
  assert.equal(bottomLane.visible,false);
  assert.equal(scene.homeOf('enemy').y,scene.homeOf('player').y);
  scene.phase = 'running';
  c.toggle(true);
  assert.equal(c.window.innerWidth,640);
  assert.equal(scene.layouts,2);
  assert.deepEqual(scene.order.player,lineup);
  assert.equal(c.start('DuelBattleScene').firstLayout.width,384);
  c.start('FarmScene');
  assert.equal(c.window.innerWidth,460);
  const landscape = camera(832,384,false,true), wide = landscape.start('DuelBattleScene');
  assert.equal(wide.firstLayout.width,832);
  assert.equal(wide.scene.homeOf('player').y,wide.scene.homeOf('enemy').y);
});

test('vertical attacks retain impact callbacks and use the new battle axis without moving home anchors', () => {
  const c = camera(384,832,false,true), scene = c.start('DuelBattleScene').scene;
  scene.standActives();
  const from = scene.fighters.get('p0'), to = scene.fighters.get('e0'), home = {...from.home};
  let impacts = 0;
  scene.presentFast({unitId:'p0',targetId:'e0',impact:() => impacts++});
  assert.equal(impacts,1);
  assert.equal(from.distance,Math.hypot(to.body.x-from.body.x,to.body.y-from.body.y));
  assert.equal(scene.throwPlanFor('p0','e0'),Math.abs(to.home.y-from.home.y));
  scene.presentCharge({unitId:'p0',targetId:'e0',move:{power:1,reach:'melee'},impact:() => impacts++});
  assert.equal(impacts,1);
  scene.delayedCharges.shift()();
  assert.equal(impacts,2);
  assert.equal(from.distance,Math.hypot(to.body.x-from.body.x,to.body.y-from.body.y));
  assert.equal(from.__yakStrikeTarget,undefined);
  from.offset = {x:20,y:3}; from.knock.x = 4;
  from.here();
  assert.equal(from.body.x,home.x);
  assert.equal(from.body.y,home.y-21);
  assert.equal(from.shadow.y,home.y-24);
  assert.deepEqual(from.home,home);
});

test('fits the six-position battle row before first layout and restores the farm camera', () => {
  for (const width of [320,384,412]) {
    const c = camera(width);
    assert.equal(c.window.innerWidth,460);
    const battle = c.start('DuelBattleScene');
    const logicalWidth = battle.firstLayout.width;
    assert.equal(battle.firstLayout.rendererWidth,logicalWidth*3);
    assert.equal(battle.firstLayout.data,'scene-data');
    // Native battle spacing is 96 px; reserve the complete health/name label.
    for (const offset of [-240,-144,-48,48,144,240]) {
      const left = (logicalWidth/2+offset-56)*width/logicalWidth;
      const right = (logicalWidth/2+offset+56)*width/logicalWidth;
      assert.ok(left >= 8 && right <= width-8,'outer battle label must fit with edge clearance');
    }
    c.start('ReactPageScene');
    assert.equal(c.window.innerWidth,logicalWidth);
    c.start('FarmScene');
    assert.equal(c.window.innerWidth,460);
    assert.equal(c.scale.width,1380);
    assert.equal(c.resizes.length,2);
    assert.deepEqual(c.warnings,[]);
  }
});

test('scene camera fitting handles an existing engine, revisits, and landscape without extra resizing', () => {
  const c = camera(384,832,true);
  c.start('DuelBattleScene');
  c.start('DuelBattleScene');
  assert.equal(c.resizes.length,1);
  c.start('SafariScene');
  assert.equal(c.window.innerWidth,460);
  c.start('DuelBattleScene');
  assert.equal(c.resizes.length,3);
  const landscape = camera(832,384);
  landscape.start('DuelBattleScene');
  assert.equal(landscape.window.innerWidth,832);
  assert.equal(landscape.window.innerHeight,384);
  assert.equal(landscape.resizes.length,0);
});

function element() {
  const attributes = new Map(), listeners = new Map();
  return {
    images:[], complete:false, connected:true,
    hasAttribute:name => attributes.has(name),
    setAttribute:(name,value = '') => attributes.set(name,value),
    getAttribute:name => attributes.has(name) ? attributes.get(name) : null,
    removeAttribute:name => attributes.delete(name),
    contains(target) { return target === this || this.images.includes(target); },
    querySelectorAll() { return this.images; },
    getBoundingClientRect:() => ({width:100,height:100}),
    addEventListener(type, callback) { listeners.set(type, callback); },
    removeEventListener(type) { listeners.delete(type); },
    emit(type) { listeners.get(type)?.({type}); }
  };
}

function layer(classes, properties = {}) {
  const e = element(), values = {...properties};
  e.children = [];
  e.classList = {contains:name => classes.split(' ').includes(name)};
  e.setClasses = value => { classes = value; };
  e.style = {
    ...properties,
    getPropertyValue:name => values[name] || '',
    setProperty(name,value) { values[name] = value; this[name] = value; },
    removeProperty(name) { delete values[name]; delete this[name]; }
  };
  e.querySelector = () => null;
  return e;
}

function watcher() {
  const warnings = [], timers = new Map();
  let observer, nextTimer = 0;
  const document = {
    head:{appendChild() {}},
    createElement:() => ({}),
    getElementById:() => null,
    contains:e => e.connected,
    addEventListener() {},
    getAnimations:() => [],
    fonts:{status:'loaded',ready:Promise.resolve(),addEventListener() {}}
  };
  const context = vm.createContext({
    document, window:{addEventListener() {}},
    console:{warn:message => warnings.push(message)},
    CSSTransition:class {},
    MutationObserver:class {
      constructor(callback) { this.callback = callback; observer = this; }
      observe(target) { this.target = target; }
      takeRecords() { return []; }
    },
    ResizeObserver:class { observe() {} unobserve() {} },
    setTimeout(callback) { const id = ++nextTimer; timers.set(id, callback); return id; },
    clearTimeout:id => timers.delete(id)
  });
  vm.runInContext(helpers, context);
  return {
    context, document, warnings, timers,
    mutate:() => observer.callback(),
    observedDocument:() => observer.target === document
  };
}

test('PvP list fitting handles loading, detail arrival, and reused non-PvP wrappers', () => {
  const start = source.indexOf('    function fitPortraitShell(');
  const fitting = source.slice(start,source.indexOf('    // Stacks the wrapper',start));
  const context = vm.createContext({fitSquadExpand() {}});
  vm.runInContext(fitting,context);
  const wrapper = layer('flex max-w-4xl');
  wrapper.closest = () => ({});
  wrapper.children = [layer('flex w-62 shrink-0 flex-col')];
  const modal = {querySelector:() => null,querySelectorAll:selector => selector.includes('max-w-4xl') ? [wrapper] : []};
  context.fitPortraitShell(modal);
  assert.ok(wrapper.hasAttribute('data-yak-pvp-columns'));
  wrapper.children.push(layer('flex min-h-0 min-w-0 flex-1'));
  context.fitPortraitShell(modal);
  assert.ok(wrapper.hasAttribute('data-yak-pvp-columns'));
  wrapper.children[0].setClasses('w-56');
  context.fitPortraitShell(modal);
  assert.ok(!wrapper.hasAttribute('data-yak-pvp-columns'));
  wrapper.children[0].setClasses('w-62');
  wrapper.closest = () => null;
  context.fitPortraitShell(modal);
  assert.ok(!wrapper.hasAttribute('data-yak-pvp-columns'));
});

test('portrait shells recognize both detail-pane breakpoints and clear stale fits', () => {
  const start = source.indexOf('    function fitPortraitShell(');
  const fitting = source.slice(start,source.indexOf('    // Stacks the wrapper',start));
  const context = vm.createContext({fitSquadExpand() {}});
  vm.runInContext(fitting,context);
  const wrapper = layer('flex max-w-4xl');
  wrapper.closest = () => null;
  wrapper.children = [layer('flex w-45'),layer('hidden flex-1 wide:flex')];
  const modal = {querySelector:() => null,querySelectorAll:selector => selector.includes('max-w-4xl') ? [wrapper] : []};
  context.fitPortraitShell(modal);
  assert.ok(wrapper.hasAttribute('data-yak-portrait-columns'));
  wrapper.children[1].setClasses('hidden flex-1 sm:flex');
  context.fitPortraitShell(modal);
  assert.ok(wrapper.hasAttribute('data-yak-portrait-columns'));
  wrapper.children[1].setClasses('hidden flex-1 not-wide:flex');
  context.fitPortraitShell(modal);
  assert.ok(!wrapper.hasAttribute('data-yak-portrait-columns'));
  wrapper.children[1].setClasses('hidden wide:flex');
  wrapper.children.push(layer('extra'));
  context.fitPortraitShell(modal);
  assert.ok(!wrapper.hasAttribute('data-yak-portrait-columns'));
  wrapper.setClasses('flex max-w-6xl');
  wrapper.children.pop();
  context.fitPortraitShell(modal);
  assert.ok(wrapper.hasAttribute('data-yak-portrait-columns'));
  assert.ok(source.includes('[data-yak-portrait-columns] > :nth-child(2) {'));
});

test('squad card expand control toggles accessibly, survives card replacement, and ignores other menus', () => {
  const start = source.indexOf('    function fitSquadExpand(');
  const end = source.indexOf('    function fitPortraitShell(',start);
  const created = [];
  const context = vm.createContext({document:{createElement(tag) {
    assert.equal(tag,'button');
    const b = element(), listeners = {};
    b.addEventListener = (name,callback) => { listeners[name] = callback; };
    b.click = () => { let stopped = false; listeners.click({stopPropagation() { stopped = true; }}); assert.ok(stopped); };
    created.push(b);
    return b;
  }}});
  vm.runInContext(source.slice(start,end),context);
  const wrapper = layer('flex max-w-4xl'), list = layer('flex w-[32%]'), detail = layer('hidden wide:flex');
  wrapper.children = [list,detail];
  let card;
  function makeCard() {
    const c = element(), header = {};
    c.querySelector = selector => selector.includes('data-yak-squad-expand-button') ? c.button || null : header;
    c.appendChild = button => { c.button = button; button.remove = () => { c.button = null; }; };
    return c;
  }
  card = makeCard();
  detail.querySelector = () => card;
  wrapper.querySelectorAll = () => card && card.button ? [card.button] : [];
  context.fitSquadExpand(wrapper);
  const button = card.button;
  assert.equal(button.type,'button');
  assert.equal(button.getAttribute('aria-expanded'),'false');
  assert.equal(button.getAttribute('aria-label'),'Expand Yakkamon details');
  assert.ok(button.innerHTML.includes('/images/ui/buttons/blue_round_button.svg'));
  context.fitSquadExpand(wrapper);
  assert.equal(created.length,1);
  button.click();
  assert.ok(wrapper.hasAttribute('data-yak-squad-expanded'));
  assert.equal(button.getAttribute('aria-expanded'),'true');
  assert.equal(button.getAttribute('aria-label'),'Collapse Yakkamon details');
  card = makeCard();
  context.fitSquadExpand(wrapper);
  assert.equal(card.button.getAttribute('aria-expanded'),'true');
  card.button.click();
  assert.ok(!wrapper.hasAttribute('data-yak-squad-expanded'));
  assert.equal(card.button.getAttribute('aria-expanded'),'false');
  card.button.click();
  list.setClasses('flex w-45');
  context.fitSquadExpand(wrapper);
  assert.ok(!wrapper.hasAttribute('data-yak-squad-expanded'));
  assert.equal(card.button,null);
  context.fitSquadExpand(wrapper);
  assert.equal(created.length,2);
});

test('squad expansion recognizes the new tag-aware minimum-height header', () => {
  const start = source.indexOf('    function fitSquadExpand(');
  const end = source.indexOf('    function fitPortraitShell(',start);
  let headerSelector;
  const card = element();
  card.querySelector = selector => {
    if (selector.includes('data-yak-squad-expand-button')) return element();
    headerSelector = selector;
    return selector.includes('.min-h-12') ? {} : null;
  };
  const detail = layer('hidden wide:flex');
  detail.querySelector = () => card;
  const wrapper = layer('flex max-w-4xl');
  wrapper.children = [layer('flex w-[32%]'),detail];
  const context = vm.createContext({});
  vm.runInContext(source.slice(start,end),context);
  context.fitSquadExpand(wrapper);
  assert.ok(headerSelector.includes(':is(.h-12, .min-h-12)'));
  assert.ok(card.hasAttribute('data-yak-squad-expand-card'));
});

test('nested tag dialog fitting uses the shell content edge and ignores other dialogs', () => {
  const start = source.indexOf('    function fitNestedTagDialogs(');
  const end = source.indexOf('    // Stacks the wrapper',start);
  const backdrop = layer('fixed inset-0');
  const tags = element();
  tags.parentElement = backdrop;
  tags.querySelector = () => ({});
  const other = element();
  other.parentElement = backdrop;
  other.querySelector = () => null;
  let left = 64;
  const modal = {
    querySelectorAll:() => [tags,other],
    querySelector:() => ({getBoundingClientRect:() => ({left})})
  };
  const context = vm.createContext({});
  vm.runInContext(source.slice(start,end),context);
  context.fitNestedTagDialogs(modal);
  assert.ok(tags.hasAttribute('data-yak-tag-dialog'));
  assert.ok(!other.hasAttribute('data-yak-tag-dialog'));
  assert.equal(backdrop.style.getPropertyValue('--yak-tag-left'),'64px');
  left = 72;
  context.fitNestedTagDialogs(modal);
  assert.equal(backdrop.style.getPropertyValue('--yak-tag-left'),'72px');
});

test('squad expansion is scoped to narrow portrait and preserves the card scroller', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const media = style.indexOf('@media (orientation: portrait) and (max-width: 639.98px)');
  assert.ok(style.indexOf('[data-yak-squad-expand-button] { display: none !important; }') < media);
  assert.ok(style.indexOf('[data-yak-squad-expanded] > :first-child { display: none !important; }') > media);
  assert.ok(style.includes('[data-yak-squad-expanded] > :nth-child(2) > [class~="lg:w-132"] { max-height: none !important;'));
  assert.ok(style.includes('[data-yak-squad-expanded] > :nth-child(2) div.grid.grid-cols-6 > [class~="col-span-3"] { grid-column: span 6 / span 6 !important; }'));
  assert.ok(style.includes('[data-yak-squad-expand-button][aria-expanded="true"] [data-yak-collapse-icon] { display: block; }'));
  assert.ok(style.includes('min-width: 0 !important; overflow: hidden !important; padding: 4px 10px !important;'));
});

test('portrait card title stays unclipped while the tab strip remains scrollable', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const header = '[data-yak-card-tabs] > div.absolute.inset-0 > div.flex.w-full > div';
  assert.ok(style.includes(header + ':first-child {\n    overflow: visible !important;'));
  assert.ok(style.includes(header + ':last-child {\n    overflow-x: auto !important;'));
});

test('portrait header reveals Codex actions for both old and current game breakpoints', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const actions = '[data-yak-portrait-shell] div.grid.shrink-0[class*="grid-cols-"] > div.justify-self-end > ';
  assert.ok(style.includes(actions + ':is([class~="sm:block"], [class~="wide:block"]) {\n    display: block !important;'));
  assert.ok(style.includes(actions + ':is([class~="sm:flex"], [class~="wide:flex"]) {\n    display: flex !important;'));
});

test('portrait squad task badges expand for wrapped labels and leave room below the sprite', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const art = '[data-yak-portrait-columns] > :nth-child(2) div.relative.min-w-0.flex-1' +
    ' > div.absolute.inset-0.flex.items-end:has(> span.absolute[class~="bottom-2"] > span.inline-flex.rounded-full)';
  assert.ok(style.includes('@media (orientation: portrait) and (max-width: 639.98px)'));
  assert.ok(style.includes(art + ' { padding-bottom: 52px !important; }'));
  assert.ok(style.includes(art + ' > span.absolute[class~="bottom-2"] > span.inline-flex.rounded-full {'));
  assert.ok(style.includes('height: auto !important; min-height: 16px !important; max-width: 100% !important;'));
});

test('trade overview portrait rules stack the two panes without changing the footer', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const overview = '[data-yak-portrait-shell] div.flex.min-h-0.flex-1.overflow-y-auto' +
    ':has(> div.flex.min-w-0.flex-1.flex-col + div.w-28.shrink-0)';
  assert.ok(style.includes('@media (orientation: portrait) and (max-width: 639.98px)'));
  assert.ok(style.includes(overview + ' { flex-direction: column !important;'));
  assert.ok(style.includes(overview + ' > div.w-28 { width: 100% !important;'));
  assert.ok(style.includes(overview + ' > :first-child > :first-child { flex-wrap: wrap !important;'));
  assert.ok(style.includes(') { max-height: 28rem !important; }'));
  assert.ok(style.includes('> div.grid.absolute[class~="top-1"][class~="right-1"] { top: 26px !important; }'));
  assert.ok(!style.includes(overview + ' > div.relative.shrink-0.h-13'));
});

test('my trades portrait rules wrap offer details and place actions on their own row', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const row = '[data-yak-portrait-shell] [class~="lg:w-176"] div.flex.min-h-11[class~="border-b"]' +
    ':has(> button.flex.min-w-0.flex-1 + span.flex.shrink-0)';
  assert.ok(style.includes('@media (orientation: portrait) and (max-width: 639.98px)'));
  assert.ok(style.includes(row + ' { flex-wrap: wrap !important;'));
  assert.ok(style.includes(row + ' > button.flex.min-w-0.flex-1 { flex: 1 1 100% !important; }'));
  assert.ok(style.includes(row + ' > span.flex.shrink-0 { margin-left: auto !important; }'));
  assert.ok(style.includes('max-width: 100% !important; flex-wrap: wrap !important; overflow-wrap: anywhere !important;'));
});

test('portrait cup layout stacks the team and rewards and gives tab groups separate rows', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const columns = '[data-yak-portrait-shell] [class~="max-w-5xl"] div.flex.min-h-0.w-full.flex-1' +
    ':has(> div.w-52.shrink-0 + div.flex.min-w-0.flex-1)';
  const tabs = '[data-yak-portrait-shell] [class~="max-w-5xl"] div.flex.w-full.justify-between' +
    ':has(+ div.flex.min-h-0.w-full.flex-1 > div.w-52.shrink-0 + div.flex.min-w-0.flex-1)';
  assert.ok(style.includes('@media (orientation: portrait) and (max-width: 639.98px)'));
  assert.ok(style.includes(columns + ' { flex-direction: column !important;'));
  assert.ok(style.includes(columns + ' > div.w-52 { width: 100% !important; max-height: 42% !important;'));
  assert.ok(style.includes(columns + ' > div.flex.min-w-0.flex-1 { width: 100% !important; flex: 1 1 0 !important; min-height: 0 !important; }'));
  assert.ok(style.includes(tabs + ' { flex-direction: column !important;'));
});

test('Battles tab shows gym challenges above the independently scrollable fighters', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const media = style.indexOf('@media (orientation: portrait) and (max-width: 639.98px)');
  const row = style.indexOf('[data-yak-battle-columns] { flex-direction: column-reverse !important; overflow: hidden !important; }');
  const fighters = style.indexOf('[data-yak-battle-columns] > :first-child {', row);
  const gym = style.indexOf('[data-yak-battle-columns] > :nth-child(2) {', fighters);
  const gymScroll = style.indexOf('[data-yak-battle-columns] > :nth-child(2) > .flex-col > .overflow-y-auto', gym);
  assert.ok(media >= 0 && row > media && fighters > row && gym > fighters && gymScroll > gym,
    'portrait Battles layout must place gym challenges before fighters');
  assert.ok(style.slice(fighters,gym).includes('min-height: 0 !important; flex: 1 1 0% !important;'),
    'fighters must fill the remaining height rather than expand over the gym');
  assert.ok(style.slice(gym,gymScroll).includes('flex: 0 0 auto !important; max-height: 55% !important;'),
    'the gym must retain its natural size with a cap for short screens');
  assert.ok(style.slice(gymScroll,gymScroll + 130).includes('min-height: 0 !important;'),
    'the existing gym list must be allowed to scroll inside its cap');
  assert.ok(!style.slice(row,gymScroll).includes('zoom:'), 'neither pane should be shrunk');
});

test('portrait requirement cards stack sections and center full names beside their quantities', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const grid = 'div[class~="grid-cols-[1fr_auto_1fr]"]' +
    ':has(> div.flex.min-h-0.min-w-0.flex-col > div.overflow-y-auto.overscroll-contain)';
  const row = grid + ' > :nth-child(3)' +
    ' div.flex.items-center[class~="border-b"]' +
    ':has(> span.flex.min-w-0.flex-1.flex-col + span.whitespace-nowrap)';
  const media = style.indexOf('@media (orientation: portrait) and (max-width: 639.98px)');
  const at = style.indexOf(grid + ' {');
  const centered = style.indexOf(row + ' { justify-content: center !important; }',at);
  const name = style.indexOf(grid + ' > :nth-child(3) .truncate.text-body.text-ink.capitalize {',centered);
  assert.ok(media >= 0 && at > media && centered > at && name > centered,
    'requirement rules must stay within the portrait-only style block');
  assert.ok(style.slice(at,centered).includes('display: flex !important; flex-direction: column !important;'));
  assert.ok(style.slice(at,centered).includes('overflow-y: auto !important; overscroll-behavior: contain !important;'));
  assert.ok(style.includes(grid + ' > :first-child > .overflow-y-auto {\n' +
    '    flex: 0 0 auto !important; flex-direction: row !important;'));
  assert.ok(style.includes(grid + ' > :nth-child(2) { display: none !important; }'));
  assert.ok(style.includes(row + ' > span.flex.min-w-0.flex-1.flex-col { flex: 0 1 auto !important; }'));
  const nameRules = style.slice(name,name + grid.length + 350);
  assert.ok(nameRules.includes('white-space: normal !important; overflow: visible !important; text-overflow: clip !important;'));
  assert.ok(nameRules.includes('overflow-wrap: anywhere !important;'));
  assert.ok(!style.slice(at,name).includes('font-size:'), 'requirement names must not be made smaller');
});

test('portrait reward strip wraps only its overflowing reward group and Trainer Centre stacks', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const reward = '[data-yak-portrait-shell] [class~="max-w-5xl"]' +
    ' div.min-w-0.flex-1.items-center:has(> span.flex-1 + span.flex.shrink-0)';
  const trainer = '[data-yak-portrait-shell] div.flex.min-h-0.flex-1.gap-4' +
    '[class~="px-4.5"][class~="pt-1"]' +
    ':has(> [class~="w-52"][class~="shrink-0"] + [class~="min-w-0"][class~="flex-1"])';
  assert.ok(style.includes('@media (orientation: portrait) and (max-width: 639.98px)'));
  // The reward group keeps its own line only when it cannot share one; the
  // label is never forced wide, so a strip that already fits stays one line.
  assert.ok(style.includes(reward + ' { flex-wrap: wrap !important; row-gap: 2px !important; }'));
  assert.ok(!style.includes(reward + ' > span.flex-1'));
  assert.ok(!style.includes(reward + ' > span.flex.shrink-0'));
  // The trainer row becomes a stacked, internally scrolling column. Its
  // columns are <section> elements, so the rules select by class only.
  assert.ok(style.includes(trainer + ' {'));
  assert.ok(style.includes('flex-direction: column !important; align-items: stretch !important; overflow-y: auto !important;'));
  assert.ok(style.includes(trainer + ' > [class~="w-52"] { width: 100% !important; flex: 0 0 auto !important; }'));
  assert.ok(style.includes(trainer + ' > [class~="min-w-0"] { width: 100% !important; flex: 0 0 auto !important; }'));
  assert.ok(!style.includes(trainer + ' > div[class~="w-52"]'));
  // Scoping guards: neither rule may reach the Trade rows or the cup columns.
  assert.ok(!style.includes('[class~="max-w-5xl"] div.min-h-11'));
  assert.ok(!style.includes('div.flex.min-h-0.flex-1.gap-4 {'));
});

test('portrait Coin Cup team builder stacks LINE above RESERVES without shrinking slots', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  assert.ok(style.includes('@media (orientation: portrait) and (max-width: 639.98px)'));
  assert.ok(style.includes('[data-yak-team-builder-window] { height: 100% !important; min-height: 0 !important; max-height: none !important; }'));
  assert.ok(style.includes('[data-yak-team-builder-bench] { padding-top: 16px !important; }'));
  assert.ok(style.includes('[data-yak-team-builder-rows] { flex-direction: column-reverse !important;'));
  assert.ok(style.includes('align-items: center !important; gap: 4px !important;'));
  assert.ok(style.includes('[data-yak-team-builder-separator] {'));
  assert.ok(style.includes('width: 65% !important; height: 0 !important; margin: 0 !important;'));
  assert.ok(style.includes('border-left: 0 !important; border-top: 2px dashed'));

  const markerAt = source.indexOf('function fitTeamBuilder(modal)');
  const fitAt = source.indexOf('    function fitModals()', markerAt);
  const callAt = source.indexOf('fitTeamBuilder(document);', fitAt);
  const layersAt = source.indexOf('var layers = root.children;', fitAt);
  assert.ok(markerAt > -1 && fitAt > markerAt && callAt > fitAt && callAt < layersAt,
    'team-builder scan must cover nested dialogs before modal fitting');
  const marker = source.slice(markerAt, source.indexOf('function fitPortraitShell(modal)', markerAt));
  assert.ok(marker.includes("classList.contains('max-h-[60%]')"));
  assert.ok(marker.includes("classList.contains('h-[min(100%,26rem)]')"));
  assert.ok(marker.includes("classList.contains('border-l-2')"));
  assert.ok(marker.includes("querySelectorAll('button').length === 3"));
  assert.ok(marker.includes("setAttribute('data-yak-team-builder-bench'"));
  assert.ok(!marker.includes('YOUR TEAM') && !marker.includes('RESERVES'),
    'team-builder detection must not depend on English text');
});

test('portrait feeding dialog stacks and wraps content while keeping its footer accessible', () => {
  const start = source.indexOf('  (function () {',source.indexOf('  /* 5. Portrait-native'));
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  let style;
  vm.runInNewContext(source.slice(start,end) + '  })();',{
    document:{createElement:() => ({}),head:{appendChild:node => { style = node.textContent; }}}
  });
  const modal = 'div.animate-modal-in:has(div.bg-paper > div.relative.flex.h-60' +
    ' > div.flex.min-h-0.flex-1.gap-3 > div[class~="w-[38%]"])';
  const body = modal + ' div.bg-paper > div.relative.flex.h-60';
  const panes = body + ' > div.flex.min-h-0.flex-1.gap-3';
  const footer = modal + ' div.bg-paper > div.relative.shrink-0.h-10';
  assert.ok(style.includes('@media (orientation: portrait) and (max-width: 639.98px)'));
  assert.ok(style.includes(body + ' {\n    height: auto !important; min-height: 0 !important; flex: 0 1 auto !important; overflow-y: auto !important;'));
  assert.ok(style.includes(panes + ' { flex-direction: column !important;'));
  assert.ok(style.includes(panes + ' ul > li > div.flex { min-height: 50px !important; flex-wrap: wrap !important;'));
  assert.ok(style.includes(footer + ' { height: 76px !important; }'));
  assert.ok(style.includes(footer + ' > div.absolute.inset-0.flex > button { grid-column: 1 !important; grid-row: 2 !important;'));
});

test('fits both passes synchronously when the root mounts after document-start registration', () => {
  const w = watcher(), calls = [];
  w.context.yakWatchWindows(() => calls.push('portrait'));
  w.context.yakWatchWindows(() => calls.push('overflow'));
  calls.length = 0;
  w.mutate();
  assert.deepEqual(calls, ['portrait','overflow']);
  assert.equal(w.observedDocument(), true);
  assert.equal(w.timers.size, 0);
});

test('HUD and scaled popup writes settle together and still handle later game mutations', () => {
  const observers = [], events = {}, windowEvents = {}, warnings = [];
  function mutate(type, attributeName) {
    for (const observer of observers) {
      if (observer.options?.[type] &&
          (type !== 'attributes' || observer.options.attributeFilter.includes(attributeName))) {
        observer.records.push({type, attributeName});
      }
    }
  }
  function style() {
    const values = new Map();
    return {
      setProperty(name, value) { values.set(name, value); mutate('attributes', 'style'); },
      removeProperty(name) { if (values.delete(name)) mutate('attributes', 'style'); }
    };
  }
  const hud = {getBoundingClientRect:() => ({left:4,right:380}),querySelectorAll:() => []};
  const tray = {
    ...element(), style:style(), firstElementChild:{style:style()}, parentElement:hud,
    getBoundingClientRect:() => ({left:4,right:304,top:760,bottom:820,width:300,height:60})
  };
  const popup = {style:style(),getBoundingClientRect:() => ({left:-128,top:200,width:640,height:400})};
  const document = {
    documentElement:{clientWidth:384,clientHeight:832},head:{appendChild() {}},
    createElement:() => ({}),getElementById:() => null,contains:() => true,
    querySelectorAll:selector => selector.includes('bottom-0') ? [tray] : [],
    addEventListener(name, callback) { events[name] = callback; }
  };
  const context = vm.createContext({
    document,window:{addEventListener(name, callback) { windowEvents[name] = callback; }},
    console:{warn:message => warnings.push(message)},
    MutationObserver:class {
      constructor(callback) { this.callback = callback; this.records = []; observers.push(this); }
      observe(target, options) { this.options = options; }
      takeRecords() { return this.records.splice(0); }
    },
    ResizeObserver:class { observe() {} unobserve() {} }
  });
  const bottom = source.slice(source.indexOf('  /* 4. Portrait layout fix'), source.indexOf('  /* 4b.'));
  vm.runInContext(bottom + '\n' + helpers, context);
  if (typeof context.yakFitBottomBar === 'function') context.yakWatchWindows(context.yakFitBottomBar);
  let popupFits = 0;
  context.yakWatchWindows(() => { popupFits++; context.yakPlaceScaled(popup,384,832); });
  function settle() {
    for (let pass = 0; pass < 10; pass++) {
      const deliveries = observers.filter(o => o.records.length).map(o => [o,o.takeRecords()]);
      if (!deliveries.length) return;
      for (const [observer, records] of deliveries) observer.callback(records);
    }
    assert.fail('HUD and popup observers keep triggering each other before the next paint');
  }
  settle();
  for (const change of [
    () => mutate('childList'),
    () => mutate('characterData'),
    () => mutate('attributes', 'data-yak-clock-tl'),
    () => mutate('attributes', 'data-yak-clock-side'),
    () => mutate('attributes', 'data-yak-bar-lg'),
    () => events.load(),
    () => windowEvents.resize()
  ]) {
    const before = popupFits;
    change();
    settle();
    assert.equal(popupFits, before + 1);
    assert.equal(tray.hasAttribute('data-yak-bottom-fit'), true);
  }
  assert.deepEqual(warnings, []);
});

test('settles finite geometry but leaves fades, decorative loops and catch reveals alone', () => {
  const w = watcher(), modal = element(), child = element();
  child.complete = true;
  modal.images.push(child);
  const animations = [
    {target:modal,key:'transform',end:600},
    {target:child,key:'opacity',end:600},
    {target:child,key:'rotate',end:Infinity},
    {target:element(),key:'transform',end:600}
  ].map(({target,key,end}) => ({
    playState:'running',playbackRate:1,finished:false,
    effect:{target,getComputedTiming:() => ({endTime:end}),getKeyframes:() => [{[key]:'value'}]},
    finish() { this.finished = true; }
  }));
  animations.push(Object.assign(new w.context.CSSTransition(), {
    ...animations[0], effect:{target:child,getComputedTiming:() => ({endTime:600}),getKeyframes:() => [{transform:'none'}]}
  }));
  w.document.getAnimations = () => animations;
  assert.equal(w.context.yakPrepareWindow(modal), true);
  assert.deepEqual(animations.map(a => a.finished), [true,false,false,false,false]);
  animations[0].finished = false;
  modal.setAttribute('data-yak-caught','');
  w.context.yakPrepareWindow(modal);
  assert.equal(animations[0].finished, false);
});

test('keeps the first render hidden until images and newly requested fonts are ready', async () => {
  const w = watcher(), modal = element(), image = element();
  modal.images.push(image);
  let fontsReady;
  w.document.fonts.status = 'loading';
  w.document.fonts.ready = new Promise(resolve => { fontsReady = resolve; });
  let visibleFits = 0;
  w.context.yakWatchWindows(() => {
    if (w.context.yakPrepareWindow(modal)) visibleFits++;
  });
  assert.equal(modal.hasAttribute('data-yak-modal-pending'), true);
  image.complete = true;
  image.emit('load');
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(visibleFits, 0);
  w.document.fonts.status = 'loaded';
  fontsReady();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(visibleFits, 1);
  assert.equal(modal.hasAttribute('data-yak-modal-pending'), false);
  assert.equal(w.timers.size, 0);
});

test('full-screen shells fit immediately without waiting for images but still wait for new fonts', async () => {
  const w = watcher(), shell = element();
  shell.images.push(...Array.from({length:500},() => element()));
  assert.equal(w.context.yakPrepareWindow(shell,true),true);
  assert.equal(shell.hasAttribute('data-yak-modal-pending'),false);
  assert.equal(w.timers.size,0);

  const otherShell = element();
  otherShell.images.push(element());
  let fontsReady, fits = 0;
  w.document.fonts.status = 'loading';
  w.document.fonts.ready = new Promise(resolve => { fontsReady = resolve; });
  w.context.yakWatchWindows(() => {
    if (w.context.yakPrepareWindow(otherShell,true)) fits++;
  });
  assert.equal(otherShell.hasAttribute('data-yak-modal-pending'),true);
  w.document.fonts.status = 'loaded';
  fontsReady();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(fits,1);
  assert.equal(otherShell.hasAttribute('data-yak-modal-pending'),false);
  assert.equal(otherShell.images[0].complete,false);
});

test('a fitted menu stays visible when new images or fonts load', () => {
  const w = watcher(), modal = element();
  modal.setAttribute('data-yak-fit','native');
  modal.images.push(element());
  w.document.fonts.status = 'loading';
  assert.equal(w.context.yakPrepareWindow(modal),true);
  assert.equal(modal.hasAttribute('data-yak-modal-pending'),false);
  assert.equal(w.timers.size,0);
});

test('full-screen shell fitting is applied in the first synchronous pass', () => {
  const start = source.indexOf('    function fitModals()');
  const end = source.indexOf('    yakWatchWindows(fitModals);',start);
  const shell = layer('flex h-full w-full');
  const header = {};
  shell.querySelector = selector => selector.includes('grid.shrink-0') ? header : null;
  const backdrop = layer('fixed');
  backdrop.children = [shell];
  backdrop.getBoundingClientRect = () => ({width:384,height:832});
  const root = {children:[backdrop]}, calls = [];
  const document = {documentElement:{clientWidth:384,clientHeight:832},getElementById:() => root};
  const context = vm.createContext({
    document,
    window:{innerWidth:384,innerHeight:832},
    getComputedStyle:node => ({position:node === backdrop ? 'fixed' : 'static',display:'flex'}),
    yakIsWorldLayer:() => false,
    fitTeamBuilder:node => calls.push(['team',node === document]),
    yakPrepareWindow:(modal,nativeShell) => { calls.push(['prepare',modal === shell,nativeShell]); return true; },
    fitPortraitShell:modal => calls.push(['layout',modal === shell]),
    DESIGN_W:640,FIT_ATTR:'data-yak-fit',console
  });
  vm.runInContext(source.slice(start,end),context);
  context.fitModals();
  assert.deepEqual(calls,[['team',true],['prepare',true,true],['layout',true]]);
  assert.ok(shell.hasAttribute('data-yak-portrait-shell'));
  assert.equal(shell.getAttribute('data-yak-fit'),'native');
});

test('image load bursts share a pre-paint fit while DOM mutations still fit immediately', () => {
  const w = watcher(), callbacks = [];
  w.context.window.requestAnimationFrame = callback => callbacks.push(callback);
  let fits = 0;
  w.context.yakWatchWindows(() => { fits++; });
  fits = 0;
  for (let i = 0; i < 500; i++) w.context.yakQueueWindowFit();
  assert.equal(callbacks.length,1);
  assert.equal(fits,0);
  w.mutate();
  assert.equal(fits,1);
  callbacks.shift()();
  assert.equal(fits,2);
  w.context.yakQueueWindowFit();
  assert.equal(callbacks.length,1);
});

test('a stalled resource does not permanently hide the window and reports the timeout', () => {
  const w = watcher(), modal = element();
  modal.images.push(element());
  let visibleFits = 0;
  w.context.yakWatchWindows(() => {
    if (w.context.yakPrepareWindow(modal)) visibleFits++;
  });
  [...w.timers.values()][0]();
  assert.equal(visibleFits, 1);
  assert.equal(modal.hasAttribute('data-yak-modal-pending'), false);
  assert.equal(w.warnings.length, 1);
  assert.equal(w.timers.size, 0);
});

test('fits the bottom action row in portrait and leaves landscape alone', () => {
  const start = source.indexOf('  /* 4c.');
  const fitting = source.slice(start, source.indexOf('  /* Shared helpers', start));
  assert.ok(start > 0, 'section 4c must exist');
  // The row keeps a child's natural width unless the fit overrode it: the
  // hint bubble stops at its min-width floor (flex shrink), everything else
  // scales with its zoom.
  function actionRow(widths) {
    const kids = widths.map((base, index) => {
      const values = {};
      return {
        base, index,
        style: {
          setProperty(name, value) { values[name] = value; },
          removeProperty(name) { delete values[name]; },
          getPropertyValue(name) { return values[name] || ''; }
        },
        querySelector(selector) { return selector === 'p' && index === 0 ? {} : null; },
        get width() {
          const zoom = parseFloat(values.zoom) || 1;
          const floor = parseFloat(values['min-width']) || 0;
          return floor || this.base * zoom;
        },
        getBoundingClientRect() { const w = this.width; return {left:0,right:w,width:w,top:0,bottom:0,height:0}; }
      };
    });
    const values = {}, attributes = new Set();
    return {
      children: kids,
      style: {
        setProperty(name, value) { values[name] = value; },
        removeProperty(name) { delete values[name]; },
        getPropertyValue(name) { return values[name] || ''; }
      },
      setAttribute(name) { attributes.add(name); },
      removeAttribute(name) { attributes.delete(name); },
      hasAttribute(name) { return attributes.has(name); },
      getBoundingClientRect: () => ({left:4,right:380,width:376,top:702,bottom:786,height:84}),
      values, attributes
    };
  }
  function fit(row, width = 384, height = 792, flexWrap = 'nowrap') {
    const context = vm.createContext({
      document: {documentElement:{clientWidth:width,clientHeight:height}, querySelectorAll:() => [row]},
      window: {innerWidth:width, innerHeight:height},
      getComputedStyle:() => ({paddingLeft:'16px', paddingRight:'12px', flexWrap}),
      console: {warn() {}}
    });
    vm.runInContext(fitting, context);
    context.yakFitActionRow();
    return row;
  }
  const span = row => row.children.reduce((total, kid) => total + kid.width, 0) +
    8 * (row.children.length - 1);

  // Hint bubble + spacer + Move / Dig up / Done: 465 px of content in a
  // 348 px row, so the buttons used to run off the right screen edge.
  const row = fit(actionRow([266,0,51,51,65]));
  assert.equal(row.hasAttribute('data-yak-action-fit'), true);
  assert.equal(row.values['column-gap'], '8px');
  assert.equal(row.children[0].style.getPropertyValue('min-width'), '191px');
  for (const button of row.children.slice(1)) {
    const zoom = parseFloat(button.style.getPropertyValue('zoom'));
    assert.ok(zoom > 0.7 && zoom < 0.8, 'buttons scale down only by what is left');
  }
  assert.ok(span(row) <= 348, 'every option stays inside the row');

  // A row with fewer options already fits: no overrides at all.
  const small = fit(actionRow([266,0,51]));
  assert.equal(small.hasAttribute('data-yak-action-fit'), false);
  assert.equal(small.children[0].style.getPropertyValue('min-width'), '');
  assert.equal(small.values['column-gap'], undefined);

  // Enough options to exhaust the bubble floor: the buttons hold MIN_ZOOM
  // and the bubble takes only the space that is left.
  const crowded = fit(actionRow([266,0,51,51,65,51,51]));
  assert.equal(crowded.hasAttribute('data-yak-action-fit'), true);
  assert.equal(parseFloat(crowded.children[1].style.getPropertyValue('zoom')), 0.5);
  assert.ok(span(crowded) <= 349);
  assert.ok(parseFloat(crowded.children[0].style.getPropertyValue('min-width')) >= 120);

  // The post-fight result sheet's row wraps: its children sit on two lines,
  // so their widths sum past one line while every right edge stays inside
  // the row. Section 4c measured that as overflow and zoomed the XP badge
  // and the button group to MIN_ZOOM, leaving ~6px labels on screen — so a
  // reflowing row that does not spill is left alone.
  const wrapped = fit(actionRow([249, 95, 356]), 384, 792, 'wrap');
  assert.equal(wrapped.hasAttribute('data-yak-action-fit'), false);
  assert.equal(wrapped.values['column-gap'], undefined);
  for (const kid of wrapped.children) {
    assert.equal(kid.style.getPropertyValue('zoom'), '');
  }

  // A reflowing row whose child really does run off the right edge still
  // gets the fit.
  const spilling = fit(actionRow([249, 95, 420]), 384, 792, 'wrap');
  assert.equal(spilling.hasAttribute('data-yak-action-fit'), true);

  // Landscape: the game's own layout, every override cleared again.
  const wide = actionRow([266,0,51,51,65]);
  wide.children[0].style.setProperty('min-width', '191px');
  wide.children[2].style.setProperty('zoom', '0.75');
  wide.setAttribute('data-yak-action-fit');
  fit(wide, 832, 384);
  assert.equal(wide.hasAttribute('data-yak-action-fit'), false);
  assert.equal(wide.children[0].style.getPropertyValue('min-width'), '');
  assert.equal(wide.children[2].style.getPropertyValue('zoom'), '');
  assert.equal(wide.values['column-gap'], undefined);
});

test('world anchors are not mistaken for modal backdrops, titles, or screen-space HUD', () => {
  const w = watcher();
  const world = layer('pointer-events-none fixed inset-0 z-50');
  world.children.push(layer('absolute flex -translate-x-1/2', {left:'374px',top:'488px'}));
  assert.equal(w.context.yakIsWorldLayer(world), true);
  assert.equal(w.context.yakIsWorldLayer(layer('pointer-events-none fixed flex -translate-x-1/2 z-50', {left:'86px',top:'479px'})), true);
  assert.equal(w.context.yakIsWorldLayer(layer('pointer-events-none fixed flex -translate-x-1/2 z-30', {left:'86px',top:'479px'})), true);
  assert.equal(w.context.yakIsWorldLayer(layer('pointer-events-none fixed flex -translate-x-1/2 z-50', {left:'50%',top:'50%'})), false);
  assert.equal(w.context.yakIsWorldLayer(layer('pointer-events-none fixed inset-safe-area z-50', {left:'4px',top:'22px'})), false);
  for (const classes of [
    'pointer-events-auto fixed inset-0 z-60',
    'pointer-events-none fixed inset-0 z-75',
    'pointer-events-none fixed inset-safe-area z-50'
  ]) assert.equal(w.context.yakIsWorldLayer(layer(classes)), false);
  const title = layer('pointer-events-none fixed inset-0 z-75');
  title.children.push(layer('absolute', {left:'100px',top:'50px'}));
  assert.equal(w.context.yakIsWorldLayer(title),false);
});

test('projects world layers with the renderer scale and removes only their legacy fits', () => {
  const w = watcher();
  const world = layer('pointer-events-none fixed inset-0 z-50');
  const health = layer('absolute flex -translate-x-1/2', {left:'374px',top:'488px',width:'640px',transform:'scale(.5875)','transform-origin':'0 0'});
  health.setAttribute('data-yak-fit','s=0.588');
  world.children.push(health);
  const hud = layer('pointer-events-none fixed inset-safe-area z-50');
  hud.querySelector = () => ({});
  const canvas = {style:{width:'460px'}};
  w.document.documentElement = {clientWidth:384,clientHeight:832,style:layer('').style};
  w.document.getElementById = () => ({children:[world,hud]});
  w.document.querySelector = () => canvas;
  w.context.yakFitWorldOverlays();
  assert.equal(Number(w.document.documentElement.style.getPropertyValue('--yak-world-zoom')),384/460);
  assert.equal(world.hasAttribute('data-yak-world-overlay'),true);
  assert.equal(health.getAttribute('data-yak-fit'),null);
  assert.equal(health.style.width,undefined);
  assert.equal(health.style.transform,undefined);
  assert.equal(health.style.left,'374px');
  assert.equal(health.style.top,'488px');
  assert.equal(hud.hasAttribute('data-yak-battle-hud'),true);
  w.document.documentElement.clientWidth = 832;
  w.document.documentElement.clientHeight = 384;
  hud.querySelector = () => null;
  w.context.yakFitWorldOverlays();
  assert.equal(w.document.documentElement.style.getPropertyValue('--yak-world-zoom'),'1');
  assert.equal(hud.hasAttribute('data-yak-battle-hud'),false);
});

test('opening and closing the battle picker keeps the same world projection', () => {
  const w = watcher();
  const world = layer('pointer-events-none fixed inset-0 z-50');
  const health = layer('absolute flex -translate-x-1/2', {left:'374px',top:'488px'});
  world.children.push(health);
  const spot = layer('pointer-events-none fixed flex -translate-x-1/2 z-50', {left:'86px',top:'479px'});
  w.document.documentElement = {clientWidth:384,clientHeight:832,style:layer('').style};
  w.document.getElementById = () => ({children:[world,spot]});
  w.document.querySelector = () => ({style:{width:'460px'}});
  for (const level of ['z-50','z-30','z-50','z-30']) {
    world.setClasses('pointer-events-none fixed inset-0 '+level);
    spot.setClasses('pointer-events-none fixed flex -translate-x-1/2 '+level);
    w.context.yakFitWorldOverlays();
    assert.equal(world.hasAttribute('data-yak-world-overlay'),true);
    assert.equal(spot.hasAttribute('data-yak-world-overlay'),true);
    assert.equal(health.getAttribute('data-yak-fit'),null);
    assert.equal(w.document.documentElement.style.getPropertyValue('--yak-world-zoom'),String(384/460));
  }
});

test('re-projects the battle "+" markers onto their dirt spots with the world zoom', () => {
  const w = watcher();
  const world = layer('pointer-events-none fixed inset-0 z-50');
  world.children.push(layer('absolute flex -translate-x-1/2', {left:'368px',top:'652px'}));
  // A marker portal (the fixed body-level wrapper the game portals per spot)...
  const marker = layer('pointer-events-none fixed z-50', {left:'80px',top:'634px'});
  // ...and a glyph whose wrapper is not one, which must be skipped.
  const other = layer('absolute flex', {left:'12px'});
  const icons = [{parentElement:marker},{parentElement:other}];
  w.document.documentElement = {clientWidth:384,clientHeight:832,style:layer('').style};
  w.document.getElementById = () => ({children:[world]});
  w.document.querySelector = () => ({style:{width:'640px'}});
  w.document.querySelectorAll = selector => selector.includes('animate-spot-plus-hover') ? icons : [];

  w.context.yakFitSpotMarkers();           // no world pass yet: the world is 1:1
  assert.equal(marker.style.zoom, undefined);

  w.context.yakFitWorldOverlays();          // portrait: the world renders at 384/640
  assert.equal(w.context.yakWorldZoom, 0.6);
  w.context.yakFitSpotMarkers();
  assert.equal(marker.style.zoom, '0.6');
  assert.equal(marker.style.left, '80px'); // the game still owns the spot coordinates
  assert.equal(marker.style.top, '634px');
  assert.equal(other.style.zoom, undefined);

  w.document.documentElement.clientWidth = 832;   // landscape: back to a 1:1 world
  w.document.documentElement.clientHeight = 384;
  w.context.yakFitWorldOverlays();
  w.context.yakFitSpotMarkers();
  assert.equal(w.context.yakWorldZoom, 1);
  assert.equal(marker.style.zoom, undefined);
});

test('post-fight result sheet wraps its button row onto its own line in portrait', () => {
  // The sheet's inner row is `flex-wrap: nowrap`, so telling the button
  // group to take a full-width basis is not enough on its own: without the
  // wrap the `flex-1` result-text block collapsed to 0px wide (224px tall)
  // on device. The rules have to ship together, in the portrait-only block
  // that already carries the battle-HUD fixes, and the button/XP sizes are
  // the ones previewed live on the Victory screen and approved.
  const rowSel = '.fixed.bottom-0 > [class~="relative"][class~="flex"][class~="items-center"][class~="gap-3"]';
  const groupSel = '.fixed.bottom-0 [class~="min-w-0"][class~="flex-1"][class~="justify-end"]';
  const rowAt = source.indexOf(rowSel);
  const groupAt = source.indexOf(groupSel);
  assert.ok(rowAt > -1, 'row wrap rule missing');
  assert.ok(groupAt > rowAt, 'button-group basis rule missing or out of order');
  const wrapAt = source.indexOf('flex-wrap: wrap !important', rowAt);
  const basisAt = source.indexOf('flex-basis: 100% !important', groupAt);
  assert.ok(wrapAt > rowAt && wrapAt - rowAt < rowSel.length + 40, 'row rule does not enable wrapping');
  assert.ok(basisAt > groupAt && basisAt - groupAt < groupSel.length + 40, 'group rule does not set the basis');
  // the buttons: 41px box, 13.6px label, 10px side padding
  const heightSelAt = source.indexOf(groupSel + ' > *', basisAt);
  const heightAt = source.indexOf('min-height: 41px !important', basisAt);
  assert.ok(heightSelAt > basisAt, 'button size rule is not scoped to the result-sheet buttons');
  assert.ok(heightAt > heightSelAt && heightAt - heightSelAt < 400, 'button min-height rule missing');
  const btnBlock = source.slice(heightSelAt, heightSelAt + 400);
  assert.ok(btnBlock.includes('font-size: 13.6px !important'), 'button label size missing');
  assert.ok(btnBlock.includes('padding-left: 10px !important'), 'button side padding missing');
  // the +50 XP panel: 48px box, 5px/12px pill padding, 17px label, all
  // scoped to this row so no other bottom sheet can match
  const xpAt = source.indexOf('[class*="isolate"] {', heightSelAt);
  assert.ok(xpAt > heightSelAt, 'XP panel rule missing');
  assert.ok(source.lastIndexOf(rowSel, xpAt) > heightSelAt, 'XP panel rule is not row-scoped');
  const xpBlock = source.slice(xpAt, xpAt + 700);
  assert.ok(xpBlock.includes('height: 48px !important'), 'XP panel height missing');
  assert.ok(xpBlock.includes('padding: 5px 12px !important'), 'XP pill padding missing');
  assert.ok(xpBlock.includes('font-size: 17px !important'), 'XP label size missing');
  // both sit inside the portrait media block that starts with the hint fix
  const blockAt = source.indexOf('top: 66px !important');
  assert.ok(blockAt > -1 && blockAt < rowAt, 'sheet rules are not in the battle-HUD portrait block');
  const blockEnd = source.indexOf('appendChild(yakWindowStyle)', xpAt);
  assert.ok(blockEnd > xpAt, 'sheet rules are outside the style block');
});

test('portrait battle reserve stacks stay in frame and remain visible with a skill row open', () => {
  const selector = '[data-yak-battle-hud] [data-hud-keep-clear]';
  const at = source.indexOf(selector + ' {');
  assert.ok(at > -1, 'battle reserve stack rule missing');
  const block = source.slice(at, at + 1200);
  assert.ok(block.includes('flex: 0 0 auto !important;'),
    'reserve stack can still shrink beside the gear control');
  assert.ok(block.includes('height: max-content !important; min-height: max-content !important;'),
    'reserve stack can still collapse below its heading and icon row');
  assert.ok(block.includes('[data-yak-battle-hud] [data-hud-keep-clear] [class*="skill-row-open_&"] {') &&
    block.includes('display: flex !important;'),
    'the game hides reserve icons during the mobile skill-row state');
  const portraitAt = source.lastIndexOf('@media (orientation: portrait) and (max-width: 639.98px)', at);
  const portraitEnd = source.indexOf('appendChild(yakWindowStyle)', at);
  assert.ok(portraitAt > -1 && portraitAt < at && portraitEnd > at,
    'reserve fix must stay in the narrow portrait battle-style block');
  assert.equal((source.match(/\[data-yak-battle-hud\] \[data-hud-keep-clear\] \{/g) || []).length, 1,
    'reserve fix should be scoped to the two battle-side reserve stacks');
});

test('bottom action row fit skips rows that reflow instead of scaling them', () => {
  // Section 4c matches `bg-blue > flex items-center gap-3`, which the
  // result sheet's row also satisfies. Its children now sit on two lines,
  // so their widths sum past one line even though nothing leaves the
  // screen — measured as overflow it zoomed the XP badge and the button
  // group to MIN_ZOOM (0.5), rendering labels ~6px tall on screen.
  const start = source.indexOf('var yakFitActionRow = (function () {');
  assert.ok(start > -1, 'action row fit missing');
  const end = source.indexOf('/* Shared helpers', start);
  const pass = source.slice(start, end);
  assert.ok(pass.includes("getComputedStyle(row).flexWrap !== 'nowrap'"),
    'action row fit has no reflow guard');
  assert.ok(pass.includes('getBoundingClientRect().right > right + 1'),
    'action row fit does not test for a real right-edge spill');
  // clearRow() has to run first so a row we skip is healed of any styles
  // an earlier pass left behind
  assert.ok(pass.indexOf('clearRow(row)') < pass.indexOf("flexWrap !== 'nowrap'"),
    'stale zoom/gap styles would survive the guard');
  assert.ok(pass.includes('MIN_ZOOM = 0.5'), 'unexpected MIN_ZOOM');
});

test('overworld top HUD drops the resource stack below the title row in portrait', () => {
  const start = source.indexOf('  /* 4e. Overworld top HUD');
  assert.ok(start > -1, 'top-HUD section missing');
  const end = source.indexOf('  /* 5. Portrait-native', start);
  assert.ok(end > start, 'top-HUD section not followed by section 5');
  let style;
  vm.runInNewContext(source.slice(start, end), {
    document: {
      getElementById: () => null,
      createElement: () => ({}),
      head: { appendChild: node => { style = node.textContent; } }
    }
  });
  assert.ok(style.includes('@media (orientation: portrait) and (max-width: 639.98px)'));
  // Scoped to the overworld stack only: inside the safe-area HUD layer, off
  // the battle HUD (whose layer carries the same inset-safe-area class), and
  // keyed on the stack's own class combination.
  assert.ok(style.includes('.fixed[class*="inset-safe-area"]:not([data-yak-battle-hud])'));
  assert.ok(style.includes('[class~="top-3"][class~="right-3"][class~="flex-col"] {'));
  assert.ok(style.includes('top: 64px !important;'));
  // Install guard: a second injection must be a no-op.
  assert.ok(source.slice(start, end).includes("getElementById('yak-world-top-hud')"));

  // Move-clock title slide: left mode pushes the cluster right, right mode
  // slides it left; Tailwind v4's centring lives in the CSS `translate`
  // property, so both rules must reset translate (transform alone is not
  // enough — verified live on device).
  const title = '[class~="top-1.5"][class~="left-1/2"]';
  assert.ok(style.includes('html[data-yak-clock-tl][data-yak-clock-side="left"]'));
  assert.ok(style.includes('html[data-yak-clock-tl][data-yak-clock-side="right"]'));
  const leftRule = style.slice(style.indexOf('[data-yak-clock-side="left"]'), style.indexOf('[data-yak-clock-side="right"]'));
  assert.ok(leftRule.includes('right: 36px !important;'), 'left mode must push the title cluster right');
  assert.ok(leftRule.includes('translate: none !important;'), 'left mode must cancel -translate-x-1/2');
  const rightRule = style.slice(style.indexOf('[data-yak-clock-side="right"]'), style.indexOf('div.absolute.top-full'));
  assert.ok(rightRule.includes('left: 36px !important;'), 'right mode must slide the title cluster left');
  assert.ok(rightRule.includes('translate: none !important;'), 'right mode must cancel -translate-x-1/2');
  assert.ok(style.includes(title), 'title-cluster selectors missing');

  // The inbox dropdown ("Ready to come out!" bubble) drops below the whole
  // stack: right-pinned to the inbox wrapper (never off-screen in left mode)
  // and pushed under the stack (bottom y=170) — clear in left, right and
  // clock-off modes alike, so this rule is not gated on the clock attrs.
  const popup = style.slice(style.indexOf('div.absolute.top-full'));
  assert.ok(popup.includes('right: 0 !important;'), 'popup must pin right of the inbox wrapper');
  assert.ok(popup.includes('margin-top: 131px !important;'), 'popup must drop below the resource stack');
  assert.ok(!style.slice(style.indexOf('div.absolute.top-full')).includes('data-yak-clock-tl'),
    'popup dodge applies with the clock setting off too');
});

test('clock row nests into the chosen top corner at screen y=14, level with the title', () => {
  const clock = fs.readFileSync(
    path.join(__dirname, '..', '..', 'main', 'assets', 'portrait-clock-fix.js'), 'utf8');
  // The GROUP offset is in zoom-local units; the app's portrait zoom is 0.78,
  // so 17.95 local renders at exactly 14 screen px — the top row the location
  // title occupies (panel y=14..63) — with section 4e sliding the title
  // cluster aside for it and dropping the resource stack to y=72 below.
  const top = /top: ([\d.]+)px !important/.exec(clock);
  assert.ok(top, 'clock GROUP top missing');
  assert.ok(Math.abs(parseFloat(top[1]) * 0.78 - 14) < 0.05,
    'clock row is no longer at screen y=14 in the title row');
  // Only while the opt-in attribute is set, portrait only.
  assert.ok(clock.includes("html[data-yak-clock-tl] ' + GROUP"));
  assert.ok(clock.includes("'@media (orientation: portrait) {'"));
  // Side-aware: base rule nests left (5.13 local = 4 screen), the right-mode
  // override swaps to right: 5.13; the inner scale grows inward from the
  // anchored corner (top left / top right) so it never leaves the screen.
  assert.ok(clock.includes("'    left: 5.13px !important;'"));
  assert.ok(clock.includes('html[data-yak-clock-tl][data-yak-clock-side="right"]'));
  assert.ok(clock.includes("'    right: 5.13px !important;'"));
  assert.ok(clock.includes("'    transform: scale(1.2) !important;'"));
  assert.ok(clock.includes("'    transform-origin: top left !important;'"));
  assert.ok(clock.includes("'    transform-origin: top right !important;'"));
  // The gear button stays bottom-right (fixed, not moved with the row).
  assert.ok(clock.includes("'    position: fixed !important;'"));
  assert.ok(clock.includes("'    bottom: 10.26px !important;'"));
});
