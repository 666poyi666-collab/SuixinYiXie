'use strict';
const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const {ROOT,OUT,ACK,FILE,hash,day,check,validate}=require('./protocol');
const {inspect,run}=require('./receiver');
const {attemptFolder,convertInk}=require('./adapters');
const review=require('./review');

class Memory {
  constructor(){ this.files=new Map(); this.writes=0; }
  async list(p){return [...this.files.keys()].filter(k=>k.startsWith(p+'/')).map(k=>k.slice(p.length+1)).reverse();}
  async read(p){return this.files.get(p)??null;}
  async put(p,text) {
    check(!this.files.has(p)||this.files.get(p)===text);
    this.files.set(p,text); this.writes++;
  }
  async replace(p,before,after) {
    check(this.files.get(p)===before);
    this.files.set(p,after); this.writes++;
    if(this.interrupt===p) {this.interrupt=null; throw Error('模拟写后中断');}
  }
  submit(e) {
    const raw=JSON.stringify(e),id=hash(raw);
    this.files.set(OUT+'/'+id+'.json',raw);
    return id;
  }
}
const source='数学/错题/cards/单测/代数.md';
const original='---\r\nitemKey: "demo"\r\nstage: 2\r\nstatus: active\r\nunknown: preserve\r\n---\r\n## 题面\r\n测试\r\n## 我的做题记录\r\n- 旧行\r\n';
function sample(data={}) {
  return {schema:1,type:'math',subject:'数学',target:source,path:source,source,page:0,version:hash(original),
    ledger:'',base:'-',previous:'',intent:hash('test'),action:'rate:3',label:'一遍通过',at:'2026-10-10T01:00:00Z',
    title:'代数',durationMs:3000,text:'',params:{itemKey:'demo'},...data};
}
function setup() {
  const io=new Memory(); io.files.set(source,original);
  const id=io.submit(sample());
  return {io,id,approved:new Set([id])};
}
test('straight highlighter and tilt survive Android to desktop history conversion',()=>{
  const e=sample({ink:{version:3,strokes:[{id:'sample',t:'highlighter',straight:true,
    p:[[0,0,.6,0,Math.PI/4,0],[1,1,.4,20,Math.PI/6,Math.PI/2]]}]}});
  const s=JSON.parse(convertInk(e)).strokes[0];
  assert.equal(s.brush.straight,true);
  assert.ok(Math.abs(s.points[0].ty+45)<1e-6);
  assert.ok(Math.abs(s.points[1].tx-30)<1e-6);
  e.ink.strokes.push(e.ink.strokes[0]);
  const raw=JSON.stringify(e);
  assert.throws(()=>validate(raw,hash(raw)));
});
test('explicit receive leaves the source untouched, then a stale source blocks import',async()=>{
  const {io,approved}=setup(); await inspect(io); assert.equal(io.writes,0);
  assert.equal((await run(io,'receive',approved)).received,1);
  assert.equal(await io.read(source),original);
  io.files.set(source,original+'new');
  assert.equal((await run(io,'apply',approved)).conflicts,1);
  assert.equal(await io.read(source),original+'new'); assert.equal(await io.read(FILE.mathLog),null);
});
test('interrupted import reuses prior versions, never duplicates history',async()=>{
  const {io,approved}=setup();
  await run(io,'receive',approved);
  io.interrupt=source;
  assert.equal((await run(io,'apply',approved)).errors,1);
  assert.equal((await run(io,'apply',approved)).applied,1);
  assert.equal((await run(io,'apply',approved)).skipped,1);
  const text=await io.read(source);
  assert.match(text,/stage: 3\r\n/); assert.match(text,/unknown: preserve\r\n/);
  assert.match(text,/- 旧行\r\n/);
  assert.equal(text.match(/<!-- study-/g).length,1);
  assert.equal((await io.read(FILE.mathLog)).trim().split('\n').length,1);
  assert.equal(await io.read(ROOT+'/原版备份/'+hash(original)+'.txt'),original);
});
test('fork, mismatch, invalid schema and unapproved IDs never select a winner',async()=>{
  const {io,id,approved}=setup();
  const other=io.submit(sample({action:'rate:4'}));
  io.files.set(OUT+'/'+hash('broken')+'.json','changed');
  const r=await run(io,'receive',approved);
  assert.equal(r.conflicts,1); assert.equal(r.invalid,1);
  assert.equal(await io.read(ACK+'/'+other+'.received.json'),null);
  assert.equal(await io.read(source),original);
  for(const e of [sample({schema:2}),sample({target:'../unrelated.md'}),sample({source:'物理/讲义.md'}),
    sample({type:'__proto__'}),sample({action:'rate:9'}),sample({previous:id,params:null})]) {
    const raw=JSON.stringify(e);
    assert.throws(()=>validate(raw,hash(raw)));
  }
});
test('first Chinese acquisition and biology have different day boundaries',()=>{
  const at='2026-10-10T15:59:00Z';
  const old={state:0,due:at,reps:0};
  const first=review.chinese(old,3,at,.9,{id:'s',chars:100},[]);
  const second=review.chinese(first,3,at,.9,{id:'s',chars:100},[{itemId:'s',at,firstStudy:true,rating:3}]);
  assert.equal(day(first.due),'2026-10-10'); assert.ok(day(second.due)>'2026-10-10');
  assert.equal(review.biology(old,4,at,.9).due,'2026-10-10T16:00:00.000Z');
  assert.equal(review.biology(old,1,at,.9).due,'2026-10-10T15:59:00.000Z');
});
test('a sync conflict appearing after preview blocks even a previously approved import',async()=>{
  const {io,approved,id}=setup();
  await run(io,'receive',approved);
  io.files.set(OUT+'/'+id+'.sync-conflict-test.json','{}');
  const before=io.writes;
  const result=await run(io,'apply',approved);
  assert.equal(result.invalid,1); assert.equal(result.applied,0);
  assert.equal(io.writes,before);
  assert.equal(await io.read(source),original);
});
function generated() {
  const io=new Memory();
  function add(root,key='') {
    for(const item of fs.readdirSync(root,{withFileTypes:true})) {
      const file=path.join(root,item.name);
      if(item.isDirectory()) add(file,key+item.name+'/');
      else if(/\.(?:json|md|mjs|jsonl)$/.test(item.name))
        io.files.set(key+item.name,fs.readFileSync(file,'utf8'));
    }
  }
  add(process.env.STUDY_FIXTURE); add(process.env.STUDY_EVENTS,OUT+'/');
  return io;
}
test('six subjects from real Java submissions, exactly once',{skip:!process.env.STUDY_EVENTS},async()=>{
  const io=generated(), all=(await inspect(io)).tasks;
  assert.equal(all.size,21);
  const approved=new Set(all.keys());
  const received=await run(io,'receive',approved);
  assert.equal(received.received,21);
  const result=await run(io,'apply',approved);
  const after=await inspect(io);
  assert.deepEqual(after.ordered.filter(t=>t.status!=='applied').map(t=>t.event.type+'/'+t.event.action),[]);
  assert.equal(result.applied,21);
  const count=io.writes;
  assert.equal((await run(io,'apply',approved)).skipped,21); assert.equal(io.writes,count);
  const read=p=>JSON.parse(io.files.get(p));
  const math=io.files.get('数学/错题/cards/样本/代数重做.md');
  assert.match(math,/wrongStatus: "corrected"/); assert.match(math,/reps: 3/); assert.match(math,/extra: preserve/);
  assert.match(math,/历史记录应保留/);
  assert.equal(read(FILE.mathLog).score,1);
  assert.equal(read(FILE.memory).score,3);
  const folder=attemptFolder('demo|代数重做');
  const attempts=await io.list(folder); assert.equal(attempts.length,1);
  assert.match(attempts[0],/^\d{13}-[a-z0-9-]+\.json$/);
  const ink=read(folder+'/'+attempts[0]);
  assert.equal(ink.version,2); assert.equal(ink.strokes[0].points.length,2);
  assert.equal(ink.strokes[0].points[0].p,.7);
  assert.equal((await io.list('物理/物理笔记/平板记录')).length,1);
  assert.equal((await io.list('数学/错题/inbox')).length,2);
  const {chinese,biology}=read(FILE.state);
  assert.equal(chinese.events.length,2); assert.equal(chinese.segments.length,1);
  assert.equal(chinese.events[0].firstStudy,true); assert.equal(chinese.events[1].firstStudy,false);
  assert.equal(biology.events.length,1);
  const atlas=read(FILE.atlas);
  assert.equal(atlas.cardEvents.length,2);
  assert.equal(atlas.cardReviews['unit:leaf'].pending,false);
  assert.equal(atlas.redos.length,2); assert.equal(atlas.redos.at(-1).answer,'否');
  const log=io.files.get(FILE.chem).trim().split('\n').map(JSON.parse);
  assert.equal(log.length,4); assert.equal(log.find(x=>x.kind==='problem').result,'待订正');
  assert.ok(log.find(x=>x.kind==='recall').sched.due);
  assert.equal(read(FILE.progress).progress.growth.resultHistory,'B');
  assert.equal(read(FILE.progress).logs.length,2);
  assert.equal(read(FILE.reading).days[1].answers.A,'AB?');
  assert.equal(read(FILE.reading).days[1].scores[0],3);
});

test('changed static material blocks import after receipt',{skip:!process.env.STUDY_EVENTS},async()=>{
  const io=generated(),tasks=(await inspect(io)).ordered;
  const selected=tasks.find(t=>t.event.type==='atlas'&&!t.event.params.child);
  assert.equal(selected.event.params.refs[FILE.rows],hash(io.files.get(FILE.rows)));
  assert.equal(selected.event.params.refs[FILE.labels],hash(io.files.get(FILE.labels)));
  const approved=new Set([selected.id]);
  await run(io,'receive',approved);
  const old=io.files.get(FILE.atlas);
  io.files.set(FILE.labels,io.files.get(FILE.labels)+'// updated');
  assert.equal((await run(io,'apply',approved)).conflicts,1);
  assert.equal(io.files.get(FILE.atlas),old);
});

test('bundled desktop adapter, actual isolated files, cache guard and read-back',{skip:!process.env.STUDY_ROUNDTRIP},async t=>{
  const dir=path.resolve(process.env.STUDY_ROUNDTRIP);
  assert.equal(path.basename(dir),'roundtrip');
  assert.ok(!fs.existsSync(dir));
  const Plugin=require('./dist/main.js');
  assert.ok(!fs.existsSync(dir));
  fs.mkdirSync(dir);
  const resolve=p=>{
    const dest=path.resolve(dir,p);
    assert.ok(dest.startsWith(dir+path.sep));
    return dest;
  };
  const app={vault:{getName:()=> 'synthetic',adapter:{getBasePath:()=>dir,
    mkdir:async p=>fs.mkdirSync(resolve(p)),
    process:async(p,fn)=>fs.writeFileSync(resolve(p),fn(fs.readFileSync(resolve(p),'utf8')))}},
    workspace:{getLeavesOfType:()=>[],onLayoutReady:fn=>fn()}};
  const commands=[], plugin=new Plugin();
  t.after(()=>plugin.onunload());
  plugin.app=app;
  plugin.addCommand=c=>commands.push(c);
  plugin.addSettingTab=()=>{};
  plugin.loadData=async()=>null;
  await plugin.onload();
  assert.equal(commands.length,2);
  const cache=new Map();
  global.localStorage={getItem:key=>cache.get(key)??null,setItem:(key,value)=>cache.set(key,value)};
  const io=new Plugin.DesktopIO(app);
  for(const [k,v] of generated().files) await io.put(k,v);
  const ids=new Set((await inspect(io)).tasks.keys());
  const before=await io.read(FILE.atlas);
  try {
    const end=Date.now()+8000;
    plugin.auto.delay=15;
    do {
      await plugin.auto.flush();
      if((await io.list(ACK)).length===ids.size) break;
      await new Promise(resolve=>setTimeout(resolve,30));
    } while(Date.now()<end);
    assert.equal((await io.list(ACK)).length,ids.size);
    assert.equal(global.studyNotices||0,0);
    assert.equal(await io.read(FILE.atlas),before);
    assert.equal(await io.read(FILE.mathLog),null);
  } finally { plugin.onunload(); }
  cache.set(io.key(),'changed outside');
  const bad=await run(io,'apply',ids);
  assert.ok(bad.conflicts>0);
  assert.equal(await io.read(FILE.atlas),before);
  cache.set(io.key(),before);
  const ok=await run(io,'apply',ids);
  assert.equal(ok.applied+bad.applied,21);
  assert.equal(cache.get(io.key()),await io.read(FILE.atlas));
  const done=await inspect(io);
  assert.equal(done.invalid,0);
  assert.equal(done.ordered.filter(t=>t.status==='applied').length,21);
  for(const file of await io.list(ACK))
    assert.deepEqual(Object.keys(JSON.parse(await io.read(ACK+'/'+file))).sort(),['at','event','schema','status']);
  await assert.rejects(io.put('../outside.json','no'));
  await assert.rejects(io.put(FILE.atlas,'different'));
  delete global.localStorage;
});

test('reviewed weekly memory engine applies an approved synthetic word only once',{
  skip:!fs.existsSync(path.join(require('node:os').homedir(),'Documents/Obsidian Vault/.obsidian/plugins/yigou-words/main.js'))||!process.env.STUDY_ROUNDTRIP
},async()=>{
  const Plugin=require('./dist/main.js'), io=new Memory();
  const word={word:'sample',sense:'样例',type:0,ex:'A sample.',source:'synthetic',zh:'样例',legacy:[]};
  const pack='const YGWeekly = '+JSON.stringify({lessons:[{no:1,items:[word]}]})+';\n';
  const data=JSON.stringify({progress:{},logs:[],settings:{}});
  io.files.set(FILE.weekly,pack);
  io.files.set(FILE.progress,data);
  const id=io.submit(sample({type:'weekly',subject:'英语',target:'1/0',path:'',source:FILE.weekly,version:hash(pack),
    title:'sample',ledger:FILE.progress,base:hash(data),params:{day:1,index:0}}));
  const ids=new Set([id]);
  const got=await Plugin.runInbox(io,'receive',ids);
  assert.equal(got.received,1);
  assert.equal(io.files.get(FILE.progress),data);
  const applied=await Plugin.runInbox(io,'apply',ids);
  assert.equal(applied.applied,1,JSON.stringify(applied));
  await Plugin.runInbox(io,'apply',ids);
  const result=JSON.parse(io.files.get(FILE.progress));
  assert.equal(result.logs.length,1);
  assert.deepEqual(Object.values(result.lessonMarks['1']),[3]);
  assert.equal(io.files.get(FILE.weekly),pack);
});
