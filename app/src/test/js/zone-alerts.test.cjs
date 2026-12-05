const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {test} = require('node:test');
const script = fs.readFileSync(path.join(__dirname, '..', '..', 'main', 'assets', 'zone-alerts.js'), 'utf8');

function watcher() {
  const messages = [], warnings = [];
  class Socket {
    addEventListener(type, listener) { if (type === 'message') this.receive = listener; }
  }
  const window = {WebSocket:Socket, YakZoneBridge:{postMessage:json => messages.push(JSON.parse(json))}};
  vm.runInNewContext(script, {window, console:{warn:message => warnings.push(message)}});
  const socket = new window.WebSocket('wss://example.invalid');
  return {
    messages, warnings,
    state(hunting, serverTime = 1000, type = 'state') {
      socket.receive({data:JSON.stringify({type,state:{hunting},serverTime})});
    }
  };
}

test('reports stock clocks but never farm timers, and excludes scripted residents', () => {
  const w = watcher();
  w.state({
    devTimeScale:1,
    grounds:{safari:{naturalCallAt:9000,seed:123,stockAnchor:50,
      stockClocks:{common:100,uncommon:200,exotic:300},
      residents:[{serial:1,tier:'common'},{serial:2,tier:'exotic',needed:true}]}},
    arrivals:{schedule:{dueAt:4000}}
  });
  assert.deepEqual(w.messages, [{
    stock:{serverTime:1000,devTimeScale:1,zones:{safari:{
      seed:123,anchor:50,clocks:{common:100,uncommon:200,exotic:300},
      held:{common:1,uncommon:0,exotic:0},residents:[1]
    }}}
  }]);
});

test('resends stock for recovery and rejects invalid server clocks', () => {
  const w = watcher();
  w.state({grounds:{}},'1000');
  assert.equal(w.messages.length,0);
  assert.equal(w.warnings.length,1);
  w.state({grounds:{}});
  w.state({grounds:{}},2000);
  assert.deepEqual(w.messages,[
    {stock:{serverTime:1000,zones:{}}},
    {stock:{serverTime:2000,zones:{}}}
  ]);
});

test('reads exact capacity from the committed map model and normalizes Clover Meadow', () => {
  const messages = [];
  let changed;
  const root = {stateNode:{}};
  root.stateNode.current=root;
  const stale = {memoizedProps:{zone:'clover'},memoizedState:{memoizedState:{held:0,capacity:9,full:false}}};
  stale.return={stateNode:{current:root}};
  const current = {
    memoizedProps:{zone:'clover'},
    memoizedState:{memoizedState:{held:2,capacity:24,full:false,fullAt:123456}},
    return:root
  };
  const bar = {__reactFiber$test:{return:stale}};
  bar.__reactFiber$test.alternate={return:current};
  const button = {querySelector:()=>bar,getAttribute:()=>'Clover Meadow'};
  vm.runInNewContext(script,{
    window:{WebSocket:class {},YakZoneBridge:{postMessage:s=>messages.push(JSON.parse(s))}},
    document:{querySelectorAll:()=>[button],addEventListener(){}},
    MutationObserver:class {constructor(cb){changed=cb;}observe(){}}
  });
  assert.deepEqual(messages,[{pins:{safari:{name:'Clover Meadow',capacity:24,held:2,full:false,fullAt:123456}}}]);
  changed();
  assert.equal(messages.length,1);
  current.memoizedState.memoizedState={held:24,capacity:24,full:true};
  changed();
  assert.equal(messages.at(-1).pins.safari.full,true);
});

test('accepts hunting snapshots carried by async action acknowledgements', () => {
  const w = watcher();
  w.state({devTimeScale:1,grounds:{}},1000,'asyncEvent.ack');
  assert.deepEqual(w.messages,[{stock:{serverTime:1000,devTimeScale:1,zones:{}}}]);
});

test('reports captured residents from the live client store without a reload or another full server state', async () => {
  const messages = [];
  let listener, wall = 10000;
  let hunting = {devTimeScale:1,grounds:{bramble:{
    seed:123,stockAnchor:50,stockClocks:{common:100,uncommon:200,exotic:300},
    residents:[{serial:1,tier:'common'},{serial:2,tier:'common'}]
  }}};
  const store = {
    getState:()=>({hunting}), getInitialState:()=>({hunting}),
    subscribe:cb=>{listener=cb;return ()=>{};}
  };
  const root = {stateNode:{}};
  root.stateNode.current=root;
  const fiber = {memoizedProps:{zone:'bramble'},return:root,memoizedState:{
    memoizedState:[()=>{},[store]],next:{memoizedState:{held:2,capacity:28,full:false}}
  }};
  const bar = {__reactFiber$test:{return:fiber}};
  const button = {querySelector:()=>bar,getAttribute:()=>'Bramble Fields'};
  class Socket {
    addEventListener(type,cb){if(type==='message')this.receive=cb;}
    send(){throw new Error('Stock observation must not send game actions');}
  }
  const window = {WebSocket:Socket,YakZoneBridge:{postMessage:s=>messages.push(JSON.parse(s))}};
  vm.runInNewContext(script,{
    window,Date:{now:()=>wall},console,
    document:{querySelectorAll:()=>[button],addEventListener(){}},
    MutationObserver:class {observe(){}}
  });
  const socket = new window.WebSocket('wss://example.invalid');
  socket.receive({data:JSON.stringify({type:'state',state:{hunting},serverTime:1000})});
  await Promise.resolve();
  const initial = messages.length;
  hunting = {...hunting,grounds:{bramble:{...hunting.grounds.bramble,residents:[{serial:2,tier:'common'}]}}};
  wall += 100;
  listener();
  assert.equal(messages.length,initial+1);
  assert.equal(messages.at(-1).stock.serverTime,1100);
  assert.equal(messages.at(-1).stock.zones.bramble.held.common,1);
  assert.deepEqual(messages.at(-1).stock.zones.bramble.residents,[2]);
  listener();
  assert.equal(messages.length,initial+1,'unchanged stock should not repeatedly repost status');
  socket.receive({data:JSON.stringify({type:'event.ack',serverTime:1200})});
  await Promise.resolve();
  assert.equal(messages.length,initial+1);
});
