'use strict';
const test=require('node:test'),assert=require('node:assert/strict');
const {REPORT,category,summarize,role,collect,evidence,DeviceReports}=require('./devices');
const hash=t=>require('node:crypto').createHash('sha256').update(t).digest('hex');
const cache='.obsidian/plugins/pdf-ink/tile-cache';
function source() {
  const id='device-alpha',peer='device-beta';
  const values={
    'db/status':{state:'idle',errors:0,needTotalItems:0},
    'system/connections':{connections:{[id]:{connected:true},[peer]:{connected:false}}},
    'stats/device':{[peer]:{lastSeen:'2026-12-28T12:28:48+08:00'}},
    'db/completion':{needBytes:3000,needItems:5,remoteState:'valid'},
    'db/remoteneed':{files:[cache+'/one','a.pdf','英语\\a.pdf.ink.json','随心一写/学习收件/提交/new.json',REPORT].map(name=>({name}))}
  };
  return {values,peers:{huawei:id,lenovo:peer},folder:'demo',get:async(route,params)=>values[route]};
}
test('count user changes separately from caches and the report itself',()=>{
  assert.equal(role('小新'),'lenovo');assert.equal(role('华为'),'huawei');assert.equal(role('other'),null);
  assert.equal(category(cache),'cache');
  assert.equal(category('随心一写/插件包/en.sxplug'),'study');
  assert.equal(category('.obsidian/plugins/yigou-words/main.js'),'study');
  assert.equal(category('英语/背单词/data/progress.json'),'study');
  assert.equal(category('数学/笔记/.data/note-reviews.jsonl'),'study');
  assert.equal(category('英语/小测.pdf.ink.json'),'ink');
  assert.equal(category(REPORT),null);
  assert.equal(summarize([{name:'a'}],4),null);
  assert.equal(summarize([{name:'a'},{name:'a'}],2),null);
});
test('offline peer and incomplete queue must not be reported as current',async()=>{
  const s=source(),snapshot=await collect(s);
  assert.deepEqual(snapshot.lenovo.queue,{pdf:1,ink:1,study:1,cache:1,other:0});
  assert.equal(snapshot.lenovo.state,'offline');assert.equal(snapshot.pc.state,'online');
  assert.equal(snapshot.huawei.state,'online');
  assert.doesNotMatch(JSON.stringify(snapshot),/device-alpha|device-beta|a.pdf|英语|demo/);
  s.values['db/completion'].needItems=9;
  assert.equal((await collect(s)).huawei.queue,null);
  s.paused=true; s.peers.huawei=null;
  const state=await collect(s);
  assert.equal(state.pc.state,'paused');assert.equal(state.huawei.state,'unknown');
});
test('report obeys opt-out and ignores unchanged state',async()=>{
  const files=new Map(),s=source();let writes=0;
  const io={active:()=>true,list:async()=>[],read:async f=>files.get(f),put:async(f,v)=>{files.set(f,v);writes++},
    replace:async(f,old,v)=>{assert.equal(old,files.get(f));files.set(f,v);writes++}};
  const worker=new DeviceReports(io,async()=>s);
  try{
    await worker.refresh();await worker.refresh();assert.equal(writes,1);
    s.values['system/connections'].connections[s.peers.huawei].connected=false;
    await worker.refresh();assert.equal(writes,2);
    worker.stop();await worker.refresh();assert.equal(writes,2);
  }finally{worker.stop();}
});
test('submission evidence requires complete matching indexed data and excludes temporary availability',async()=>{
  const s=source(),r={},raw='{"test":true}',digest=hash(raw);
  const io={list:async()=>[digest+'.json'],stamp:async()=>'1/100/1/0',read:async()=>raw};
  s.values['db/file']={local:{size:raw.length,blocksHash:'block'},global:{blocksHash:'block'},
    availability:[{id:s.peers.lenovo,fromTemporary:true},{id:s.peers.huawei,fromTemporary:false}]};
  await evidence(s,r,io);assert.deepEqual(r.events,[{digest,huawei:true,lenovo:false}]);
  s.values['db/file'].global.blocksHash='other';
  await evidence(s,r,io);assert.deepEqual(r.events,[]);
});
