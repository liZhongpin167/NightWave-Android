// Offline contract test. No account, SDK, network, audio or WebView.
const fs = require("node:fs");
const vm = require("node:vm");
const assert = require("node:assert/strict");
const html = fs.readFileSync(__dirname + "/../../main/assets/apple/player.html", "utf8");
const script = html.split('<script nonce="NWAPPLE">')[1].split("</script>")[0];
const tick = () => new Promise(done => setImmediate(done));
const calls = [], events = [], button = {disabled:true};
let connect, timer;
const player = {
  authorize: async () => 'test-only',
  setQueue: async opts => { calls.push(opts.song); assert.equal(opts.startPlaying,false); },
  play: async () => { calls.push("play"); player.isPlaying = true; },
  pause: async () => { calls.push("pause"); player.isPlaying = false; },
  seekToTime: async seconds => { player.currentPlaybackTime = seconds; },
  unauthorize: async () => { calls.push("logout"); }
};
const port = {postMessage: text => events.push(JSON.parse(text))};
const command = (op, seq, value = "") => port.onmessage({data:JSON.stringify({op,seq,value})});
const context = {
  MusicKit: {configure:async opts=>assert.equal(opts.developerToken,"test.dev.token"), getInstance:()=>player},
  document:{getElementById:()=>button},
  window:{addEventListener:(_,cb)=>{connect=cb},removeEventListener:()=>{}},
  setInterval:f=>{timer=f}
};
vm.runInNewContext(script,context);
(async () => {
  await connect({ports:[port], data:"test.dev.token"});
  assert.equal(events.at(-1).kind,"ready");
  await command("start",1,"123"); await tick();
  assert.deepEqual(calls,[]);
  await button.onclick();
  assert.equal(events.at(-1).kind,"authorized");
  assert.deepEqual(calls,[]);
  command("start",2,"123"); command("start",3,"234"); await tick();
  assert.deepEqual(calls,["234","play"]);
  assert.equal(events.at(-1).seq,3);
  await command("seek",3,"1700"); await tick(); timer();
  assert.equal(events.at(-1).ms,1700);
  await command("pause",3); await tick();
  assert.equal(events.at(-1).playing,false);
  await command("play",3); await tick();
  assert.equal(events.at(-1).playing,true);
  await command("logout",3); await tick();
  assert.equal(events.at(-1).kind,"closed");
  await command("start",4,"456"); await tick();
  assert.equal(calls.at(-1),"logout");
  console.log("PASS: auth gate / no auto-start / rapid selection / ms conversion / pause-resume / logout gate");
})().catch(e=>{ console.error(e);process.exitCode=1; });