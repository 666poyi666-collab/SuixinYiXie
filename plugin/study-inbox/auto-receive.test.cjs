'use strict';
const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const os=require('node:os');
const {ROOT,OUT,ACK,hash,check}=require('./protocol');
const {AutoReceiver}=require('./auto-receive');
const {record,run}=require('./receiver');

class Inbox {
  constructor(){ this.files=new Map(); this.writes=[]; this.reads=[]; this.lists=0; }
  async list(dir) {
    this.lists++;
    return [...this.files.keys()].filter(p=>p.startsWith(dir+'/')).map(p=>p.slice(dir.length+1)).reverse();
  }
  async stamp(p){return this.files.has(p)?hash(this.files.get(p)):null;}
  async read(p){this.reads.push(p); return this.files.get(p)??null;}
  async put(p,raw,active=()=>true) {
    await this.beforeWrite?.(p);
    check(active()&&!this.files.has(p));
    this.writes.push(p); this.files.set(p,raw);
  }
  submit(overrides={}) {
    const name='物理/物理笔记/样本.md';
    const raw=JSON.stringify({schema:1,type:'note',subject:'物理',target:name,path:name,source:name,page:0,
      version:hash('测试文章'),ledger:'',base:'-',previous:'',intent:hash('test'),action:'note',label:'追加笔记',
      at:'2026-10-10T01:00:00Z',title:'测试内容',durationMs:1000,text:'合成记录',params:{},...overrides});
    const id=hash(raw);
    this.files.set(OUT+'/'+id+'.json',raw);
    return id;
  }
}
const md=id=>ROOT+'/已收/'+id+'.md';
const file=id=>OUT+'/'+id+'.json';
function setup(t) {
  const io=new Inbox(),id=io.submit(),locks={busy:false};
  const auto=new AutoReceiver(io,async work=>{
    if(locks.busy) return false;
    locks.busy=true;
    try {await work(); return true;} finally {locks.busy=false;}
  },{delay:30000,interval:60000});
  auto.start(); t.after(()=>auto.stop());
  return {io,id,auto,locks};
}
test('silent receive creates only immutable copies and minimal receipts, in parent order',async t=>{
  const {io,id,auto}=setup(t);
  const second=io.submit({previous:id,text:'下一条'});
  await auto.flush();
  assert.deepEqual(io.writes,[md(id),record(id,'received'),md(second),record(second,'received')]);
  for(const event of [id,second]) {
    const ack=JSON.parse(io.files.get(record(event,'received')));
    assert.deepEqual(ack,{schema:1,event,status:'received',at:ack.at});
    assert.ok(Number.isFinite(Date.parse(ack.at)));
  }
  assert.ok(io.reads.every(p=>p.startsWith(ROOT+'/')));
  assert.ok(!JSON.stringify([...auto.cache.values()]).includes('合成记录'));
  io.reads=[];const count=io.lists;
  auto.notify(file(id));auto.notify(file(id));auto.notify(file(second));
  await auto.flush();
  assert.deepEqual(io.reads,[]); assert.equal(io.lists,count);
  const third=io.submit({text:'增量记录',previous:second});
  auto.notify(file(third)); await auto.flush();
  assert.equal(io.lists,count);
  assert.ok(!io.reads.includes(file(id))&&!io.reads.includes(file(second)));
  io.reads=[]; auto.notify(); await auto.flush();
  assert.deepEqual(io.reads,[]); assert.equal(io.writes.length,6);
});
test('partial upload, sync conflict, stale copy, broken receipt, fork or orphan all suspend writes',async t=>{
  for(const simulate of [
    (io,id)=>io.files.set(file(id),'{'),
    (io,id)=>io.files.set(OUT+'/'+id+'.sync-conflict-test.json','{}'),
    (io,id)=>io.files.set(ACK+'/'+id+'.received.sync-conflict-test.json','{}'),
    (io,id)=>io.files.set(md(id),'有改动'),
    (io,id)=>io.files.set(record(id,'received'),'{}'),
    (io,id)=>io.files.set(record(id,'conflict'),JSON.stringify({schema:1,event:id,status:'conflict',at:'2026-01-01T00:00:00Z'})),
    io=>io.submit({text:'另一分支'}),
    io=>io.submit({previous:hash('gone')}),
    (io,id)=>io.submit({previous:id,at:'2025-01-01T00:00:00Z'}),
    io=>io.submit({schema:2}),
    io=>io.submit({type:'math',subject:'数学',ink:{version:3,strokes:[{}]}})
  ]) {
    const {io,id,auto}=setup(t);
    simulate(io,id); await auto.flush();
    assert.deepEqual(io.writes,[]);
    auto.stop();
  }
});
test('missing prior files block new events until synchronization recovers',async t=>{
  const {io,id,auto}=setup(t); await auto.flush();
  const old=io.files.get(file(id));
  io.files.delete(file(id)); io.submit({previous:id}); auto.notify();
  await auto.flush(); assert.equal(io.writes.length,2);
  io.files.set(file(id),old);auto.notify(file(id));await auto.flush();
  assert.equal(io.writes.length,4);
});
test('an unfinished file pauses writes without re-reading old submissions on every event',async t=>{
  const {io,id,auto}=setup(t);
  const bad=file(hash('upload'));
  io.files.set(bad,'{');
  await auto.flush();
  assert.equal(io.writes.length,0);
  const lists=io.lists; io.reads=[];
  for(let n=0;n<10;n++) {
    auto.notify(file(id)); await auto.flush();
  }
  assert.equal(io.lists,lists);
  assert.equal(io.reads.length,0);
  io.files.delete(bad); auto.notify(bad); await auto.flush();
  assert.equal(io.writes.length,2);
});
test('interruption during startup retains unchecked siblings, including forks',async t=>{
  const {io,id,auto}=setup(t);
  io.submit({text:'同一前序的分支'});
  const original=io.read.bind(io);
  let interrupted=false;
  io.read=async p=>{
    if(!interrupted) { interrupted=true; auto.notify(file(id)); }
    return original(p);
  };
  await auto.flush(); await auto.flush();
  assert.equal(io.writes.length,0);
});
test('coalesces overlapping runs and respects the manual lock',async t=>{
  const {io,auto,locks}=setup(t); locks.busy=true;
  await auto.flush(); assert.equal(io.lists,0);
  locks.busy=false;
  await Promise.all([auto.flush(),auto.flush(),auto.flush()]);
  assert.equal(io.writes.length,2);
  auto.notify(); await auto.flush(); assert.equal(io.writes.length,2);
});
test('unload before a write aborts it, unload between copy and ack leaves manual fallback',async t=>{
  for(const stage of ['md','json']) {
    const {io,id,auto}=setup(t);
    io.beforeWrite=async p=>{if(p.endsWith('.'+stage)) auto.stop();};
    await auto.flush();
    assert.equal(io.writes.length,stage==='md'?0:1);
    assert.ok(!io.files.has(record(id,'received')));
    auto.notify(); await auto.flush(); assert.equal(io.writes.length,stage==='md'?0:1);
    if(stage==='md') {
      io.beforeWrite=null;
      assert.equal((await run(io,'receive',new Set([id]))).received,1);
    }
  }
});
test('late conflicting sibling cancels work before publication',async t=>{
  const {io,auto}=setup(t);
  io.beforeWrite=async()=>auto.notify(file(io.submit({text:'同时提交'})));
  await auto.flush(); assert.equal(io.writes.length,0);
  await auto.flush(); assert.equal(io.writes.length,0);
});
test('bundled desktop listener sees new nested folders, supports disable and unload without notifications',
  {skip:!process.env.STUDY_ROUNDTRIP,timeout:18000},async t=>{
  const Plugin=require('./dist/main.js');
  const root=fs.mkdtempSync(path.join(os.tmpdir(),'study-watch-'));
  const resolve=p=>path.join(root,p);
  const app={vault:{adapter:{getBasePath:()=>root,mkdir:async p=>fs.mkdirSync(resolve(p))}},
    workspace:{onLayoutReady:fn=>fn(),getLeavesOfType:()=>[]}};
  const config=[],commands=[],settings=[];
  const plugin=new Plugin();
  t.after(()=>{plugin.onunload(); fs.rmSync(root,{recursive:true,force:true});});
  plugin.app=app;
  plugin.addCommand=c=>commands.push(c); plugin.addSettingTab=tab=>settings.push(tab);
  plugin.loadData=async()=>({autoReceive:false}); plugin.saveData=async data=>config.push(data);
  await plugin.onload(); assert.equal(plugin.auto,null);
  assert.equal(commands.length,2); assert.equal(settings.length,1);
  await plugin.setAuto(true);
  plugin.auto.delay=40;
  await plugin.auto.flush();
  assert.deepEqual(fs.readdirSync(root),[]);
  const inbox=new Inbox(),first=inbox.submit();
  const save=id=>{
    fs.mkdirSync(resolve(OUT),{recursive:true});
    fs.writeFileSync(resolve(file(id)),inbox.files.get(file(id)));
  };
  const waitFor=async pred=>{
    const start=Date.now();
    while(!pred()&&Date.now()-start<4500) await new Promise(r=>setTimeout(r,25));
    assert.ok(pred());
  };
  save(first);
  await waitFor(()=>fs.existsSync(resolve(record(first,'received')))&&!plugin.busy);
  const next=inbox.submit({previous:first});
  save(next);
  await waitFor(()=>fs.existsSync(resolve(record(next,'received')))&&!plugin.busy);
  await plugin.setAuto(false);
  assert.deepEqual(config,[{autoReceive:true},{autoReceive:false}]);
  const last=inbox.submit({previous:next}); save(last);
  await new Promise(r=>setTimeout(r,150));
  assert.ok(!fs.existsSync(resolve(md(last))));
  await plugin.setAuto(true); plugin.onunload();
  assert.equal(plugin.auto,null); assert.equal(global.studyNotices||0,0);
  await assert.rejects(plugin.io.put(md(last),'测试'));
  assert.ok(!fs.existsSync(resolve(md(last))));
});

test('packaged commands keep manual receipt, opt-in selection and cancellation separate',
  {skip:!process.env.STUDY_ROUNDTRIP,timeout:10000},async t=>{
  const Plugin=require('./dist/main.js');
  const root=fs.mkdtempSync(path.join(os.tmpdir(),'study-command-')),commands={};
  const plugin=new Plugin();
  t.after(()=>{plugin.onunload(); fs.rmSync(root,{recursive:true,force:true});});
  plugin.app={vault:{adapter:{getBasePath:()=>root,mkdir:async p=>fs.mkdirSync(path.join(root,p))}},
    workspace:{onLayoutReady:fn=>fn(),getLeavesOfType:()=>[]}};
  plugin.addCommand=c=>{commands[c.id]=c.callback;};
  plugin.addSettingTab=()=>{};
  plugin.loadData=async()=>({autoReceive:false});
  await plugin.onload();
  const io=plugin.io, sample=new Inbox(),id=sample.submit();
  const input='物理/物理笔记/样本.md',target='物理/物理笔记/平板记录';
  await io.put(input,'测试文章'); await io.put(file(id),sample.files.get(file(id)));
  const select=async mode=>{
    await commands[mode]();
    const page=plugin.modal.contentEl.children;
    return {check:page[1].children[0].children[0],button:page[2]};
  };
  const idle=async()=>{
    for(let i=0;i<200&&plugin.busy;i++) await new Promise(r=>setTimeout(r,10));
    assert.equal(plugin.busy,false);
  };
  const receive=await select('receive');
  assert.equal(receive.check.checked,true);
  receive.button.onclick(); await idle();
  assert.ok(await io.read(record(id,'received'))); assert.deepEqual(await io.list(target),[]);
  const cancel=await select('apply'); assert.equal(cancel.check.checked,false);
  cancel.button.onclick(); assert.ok(plugin.modal);
  plugin.modal.close(); cancel.check.checked=true; cancel.button.onclick();
  assert.deepEqual(await io.list(target),[]);
  const apply=await select('apply');
  apply.check.checked=true;
  const later=sample.submit({previous:id,text:'较晚到达'});
  await io.put(file(later),sample.files.get(file(later)));
  apply.button.onclick(); await idle();
  assert.equal((await io.list(target)).length,1);
  assert.ok(await io.read(record(id,'applied')));
  assert.equal(await io.read(record(later,'received')),null);
  assert.equal(await io.read(input),'测试文章');
});
