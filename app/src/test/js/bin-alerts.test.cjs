const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {test} = require('node:test');

const script = fs.readFileSync(path.join(__dirname, '..', '..', 'main', 'assets', 'bin-alerts.js'), 'utf8')
  .replace("new Function('url', 'return import(url)')", 'window.__testLoad');

function fixture() {
  let now = 1000000, listener, timer;
  const messages = [], warnings = [];
  const state = {
    player:{id:'local-player'}, bins:{contents:{'bin:wood':{wood:5}}},
    storage:{upgrades:{wood:2,berry:0}}, expansions:{level:10}, assignments:{settledAt:1}
  };
  const store = {getState:() => state, getInitialState:() => state,
    subscribe:fn => {listener=fn; return () => {};}};
  const module = vm.runInNewContext(`
    var ko = {wood:1, berry:1};
    function ja(e,t){return {id:'bin:'+t,kind:t}}
    function oh(e,t){return t==='wood'?e.storage.upgrades.wood*50:50}
    ({ list:function gw(e){return Object.keys(ko).flatMap(t=>ja(e,t)??[])},
       capacity:function mw(e,t){return oh(e,t.slice(4))} })`);
  const fiber = {memoizedState:{memoizedState:[null,[store]]}};
  const node = {__reactFiber$test:fiber};
  const document = {getElementById:() => ({querySelectorAll:() => [node]}),addEventListener() {}};
  const window = {
    YakZoneBridge:{postMessage:json => messages.push(JSON.parse(json))},
    performance:{getEntriesByType:() => [{name:'https://yakkamon.com/assets/yakkamonListings-test.js'}]},
    crypto:{subtle:{digest:(_algorithm, bytes) => Promise.resolve(new Uint8Array(32).fill(bytes[0]).buffer)}},
    __testLoad:() => Promise.resolve(module), requestAnimationFrame:fn => fn(),
    setInterval:fn => {timer=fn;}
  };
  class Clock extends Date { static now() { return now; } }
  vm.runInNewContext(script,{window,document,Date:Clock,TextEncoder,Uint8Array,Promise,console:{warn:message => warnings.push(message)},
    MutationObserver:class {observe() {}}});
  return {state,store,module,messages,warnings,advance(ms){now+=ms;},update(){listener();},tick(){timer();}};
}

const settle = () => new Promise(resolve => setImmediate(resolve));

test('discovers installed bins, actual capacities and empty bins without sending game actions', async () => {
  const w=fixture();
  await settle();
  assert.equal(w.messages.length,1);
  const report=w.messages[0].bins;
  assert.match(report.player,/^[0-9a-f]{64}$/);
  assert.deepEqual(report.items,[{id:'bin:wood',kind:'wood',amount:5,capacity:100},
    {id:'bin:berry',kind:'berry',amount:0,capacity:50}]);
  assert.equal(report.observedAt,1000000);
  assert.ok(!JSON.stringify(report).includes('local-player'), 'raw player ID must stay in the page');
  assert.equal(w.warnings.length,0);
});

test('reports progress and idle samples, and immediately invalidates a collected or upgraded bin', async () => {
  const w=fixture(); await settle();
  w.advance(1000); w.state.bins.contents['bin:wood'].wood=6; w.update();
  assert.equal(w.messages.length,1, 'rapid gains are batched');
  w.advance(14000); w.tick();
  assert.equal(w.messages.at(-1).bins.items[0].amount,6);
  w.advance(30000); w.tick();
  assert.equal(w.messages.length,3, 'idle observations detect stalled production');
  w.advance(1000); w.state.bins.contents['bin:wood'].wood=1; w.update();
  assert.equal(w.messages.at(-1).bins.items[0].amount,1, 'collection invalidates promptly');
  w.advance(1000); w.state.storage.upgrades.wood=3; w.update();
  assert.equal(w.messages.at(-1).bins.items[0].capacity,150, 'upgrades invalidate promptly');
});

test('a different player receives a different local identity and fresh bin snapshot', async () => {
  const w=fixture(); await settle();
  const old=w.messages[0].bins.player;
  w.state.player.id='other-player'; w.advance(1000); w.update(); await settle();
  assert.notEqual(w.messages.at(-1).bins.player,old);
  assert.equal(w.messages.length,2);
});

test('fails closed when the game capacity model is unrecognised or totals are invalid', async () => {
  const w=fixture();
  w.module.capacity=function unrelated() { throw new Error('must not run'); };
  await settle();
  assert.equal(w.messages.length,0);
  const v=fixture();
  v.state.bins.contents['bin:wood'].wood=101;
  await settle();
  assert.equal(v.messages.length,0);
});
