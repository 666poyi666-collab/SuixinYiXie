'use strict';
const {ROOT,OUT,ACK,FILE,check,hash,digest,parse,validate,Conflict}=require('./protocol');
const {apply,summary}=require('./adapters');

const record=(id,status)=>ACK+'/'+id+'.'+status+'.json';
const backup=version=>ROOT+'/原版备份/'+version+'.txt';
const intent=id=>ROOT+'/导入准备/'+id+'.json';
function receipt(raw,id,status) {
  const ack=parse(raw);
  check(ack.schema===1&&ack.event===id&&ack.status===status&&typeof ack.at==='string'&&
        Number.isFinite(Date.parse(ack.at)),'无效回执');
  return ack;
}
const changed=(from,to,links)=>{
  if(from===to) return true;
  const seen=new Set([from]);
  for(const key of seen) for(const link of links) if(link.before===key) {
    if(link.after===to) return true;
    seen.add(link.after);
  }
  return false;
};

// All writes are derived again from the verified event and current plugin files. A plan
// stores only version transitions. It is never a source of paths or executable operations.
class Transaction {
  constructor(io,task,links) {
    this.io=io; this.task=task; this.links=links; this.reads=new Map(); this.outputs=new Map();
  }
  async begin() {
    const {id,event:e}=this.task;
    const raw=await this.io.read(intent(id));
    this.plan=raw==null?null:parse(raw);
    if(this.plan) check(this.plan.schema===1&&this.plan.event===id&&Array.isArray(this.plan.changes),'导入准备文件不匹配');
    if(e.source) await this.get(e.source,e.version);
    if(e.ledger) await this.get(e.ledger,e.base);
    for(const [path,version] of Object.entries(e.params.refs||{})) await this.get(path,version);
  }
  async get(path,expected) {
    if(!this.reads.has(path)) {
      const raw=await this.io.read(path);
      let prior=raw;
      const pending=this.plan?.changes.find(x=>x.path===path);
      if(pending) {
        check((digest(pending.before)||pending.before==='-')&&digest(pending.after));
        if(hash(raw)===pending.after) {
          prior=pending.before==='-'?null:await this.io.read(backup(pending.before));
        }
        check(hash(prior)===pending.before,'导入中断后资料已被其他操作更新');
      }
      this.reads.set(path,{prior,raw});
    }
    const data=this.reads.get(path).prior;
    if(expected!==undefined) {
      const history=this.links.get(path)||[];
      check(changed(expected,hash(data),history),'原资料或进度已在其他位置更新');
    }
    return data;
  }
  async set(path,body) {
    check(typeof body==='string'&&!this.outputs.has(path),'导入目标重复');
    const prior=await this.get(path);
    if(prior!==body) this.outputs.set(path,body);
  }
  async create(path,body) {
    const old=await this.get(path);
    check(old==null||old===body,'同名文件已有不同内容');
    await this.set(path,body);
  }
  async append(path,event) {
    const raw=await this.get(path)||'';
    const rows=raw.split(/\r?\n/).filter(line=>line.trim()).map(parse);
    const old=rows.find(row=>row.key===event.key||row.studyEvent===this.task.id);
    if(old) {
      check(JSON.stringify(old)===JSON.stringify(event),'同一操作号出现不同内容');
      return;
    }
    await this.set(path,raw+(raw&&!raw.endsWith('\n')?'\n':'')+JSON.stringify(event)+'\n');
  }
  async commit() {
    const {id}=this.task, changes=[];
    for(const [path,body] of this.outputs) changes.push({path,before:hash(this.reads.get(path).prior),after:hash(body)});
    if(this.plan) check(JSON.stringify(changes)===JSON.stringify(this.plan.changes),'重试结果与原计划不一致');
    for(const [path,read] of this.reads) {
      check((await this.io.read(path))===read.raw,'核对期间资料发生改变');
      if(this.outputs.has(path)) await this.io.ready?.(path,read.prior,this.outputs.get(path));
    }
    for(const change of changes) if(change.before!=='-')
      await this.io.put(backup(change.before),this.reads.get(change.path).prior);
    await this.io.put(intent(id),JSON.stringify({schema:1,event:id,changes}));
    for(const [path,body] of this.outputs) {
      const {prior,raw}=this.reads.get(path);
      if(raw!==body) {
        if(prior==null) await this.io.put(path,body);
        else await this.io.replace(path,prior,body);
      }
      check(await this.io.read(path)===body,'未能读回导入结果');
      await this.io.finish?.(path,prior,body);
    }
    return changes;
  }
}

async function inspect(io) {
  const tasks=new Map(), siblings=new Map(), links=new Map();
  let invalid=0;
  const damaged=new Set();
  function unexpected(file) {
    if(!/\.(?:md|json)$|sync-conflict|\.tmp$/i.test(file)) return;
    invalid++;
    const prefix=/^([a-f0-9]{64})/i.exec(file);
    if(prefix) damaged.add(prefix[1].toLowerCase());
  }
  for(const file of await io.list(OUT)) {
    const match=/^([a-f0-9]{64})\.json$/.exec(file);
    if(!match) { unexpected(file); continue; }
    const id=match[1];
    try {
      const event=validate(await io.read(OUT+'/'+file),id);
      const key=event.type+'/'+event.target;
      const sibling=JSON.stringify([key,event.previous]);
      siblings.set(sibling,(siblings.get(sibling)||0)+1);
      const strokes=event.ink?.strokes.length||0;
      delete event.ink; // Reload one approved event at a time, never retain a whole history of ink in the modal.
      tasks.set(id,{id,event,key,sibling,status:'',strokes});
    } catch(err) { if(!(err instanceof Conflict)) throw err; invalid++; }
  }
  for(const file of await io.list(ROOT+'/已收')) if(!/^[a-f0-9]{64}\.md$/.test(file)) unexpected(file);
  for(const file of await io.list(ACK)) {
    const match=/^([a-f0-9]{64})\.(received|applied|conflict)\.json$/.exec(file);
    if(!match) { unexpected(file); continue; }
    const [,id,status]=match,task=tasks.get(id);
    if(!task) { invalid++; continue; }
    try {
      const ack=receipt(await io.read(ACK+'/'+file),id,status);
      if(status==='received') task.received=true;
      if(status==='applied') {
        const plan=parse(await io.read(intent(id)));
        check(plan.schema===1&&plan.event===id&&Array.isArray(plan.changes)&&
              (!ack.changes||JSON.stringify(plan.changes)===JSON.stringify(ack.changes)),'导入回执与准备记录不匹配');
        for(const x of plan.changes) {
          if(!links.has(x.path)) links.set(x.path,[]);
          links.get(x.path).push(x);
        }
      }
      if(status==='applied'||!task.status||status==='conflict'&&task.status!=='applied') task.status=status;
    } catch(err) { if(!(err instanceof Conflict)) throw err; task.invalid=true; invalid++; }
  }
  for(const id of damaged) if(tasks.has(id)) tasks.get(id).invalid=true;
  const ordered=[], pending=new Map([...tasks].sort(([,a],[,b])=>Date.parse(a.event.at)-Date.parse(b.event.at)));
  while(pending.size) {
    const n=pending.size;
    for(const [id,t] of pending) {
      const parent=t.event.previous;
      if(parent&&pending.has(parent)) continue;
      const prev=tasks.get(parent);
      if((parent&&(!prev||prev.key!==t.key||prev.blocked||Date.parse(prev.event.at)>Date.parse(t.event.at)))||
         siblings.get(t.sibling)>1||t.invalid) t.blocked=true;
      ordered.push(t); pending.delete(id);
    }
    if(n===pending.size) {
      for(const task of pending.values()) { task.blocked=true; ordered.push(task); }
      break;
    }
  }
  return {ordered,tasks,links,invalid};
}

async function acknowledge(io,id,status,active=()=>true) {
  const path=record(id,status), old=await io.read(path);
  if(old!=null) {
    receipt(old,id,status);
    return;
  }
  if(active()) await io.put(path,JSON.stringify({schema:1,event:id,status,at:new Date().toISOString()}),active);
}

// Pass the exact previewed IDs. A file synchronized while the confirmation is on screen waits for the next command.
async function run(io,mode,approved) {
  check(mode==='receive'||mode==='apply','未知命令');
  const {ordered,tasks,links,invalid}=await inspect(io);
  const result={received:0,applied:0,conflicts:0,invalid,skipped:0,errors:0};
  for(const t of ordered) {
    const {id}=t;
    if(!approved.has(id)||t.status==='applied'||mode==='receive'&&t.status==='received') { result.skipped++; continue; }
    try {
      check(!t.blocked,'提交有分支、缺少前序或回执有误');
      const e=validate(await io.read(OUT+'/'+id+'.json'),id);
      const prev=tasks.get(e.previous);
      check(!prev||(mode==='apply'?prev.status==='applied':['received','applied'].includes(prev.status)),'前一条尚未处理');
      if(mode==='receive') {
        await io.put(ROOT+'/已收/'+id+'.md',summary(e,id));
        await acknowledge(io,id,'received');
        t.status='received'; result.received++;
      } else {
        check(t.received&&['received','conflict'].includes(t.status)&&await io.read(ROOT+'/已收/'+id+'.md')===summary(e,id),
              '尚未收件或收件副本已更改');
        const tx=new Transaction(io,t,links);
        await tx.begin();
        await apply(tx,e,id);
        const changes=await tx.commit();
        await acknowledge(io,id,'applied');
        for(const change of changes) {
          if(!links.has(change.path)) links.set(change.path,[]);
          links.get(change.path).push(change);
        }
        t.status='applied'; result.applied++;
      }
    } catch(err) {
      if(err instanceof Conflict) {
        result.conflicts++; t.status='conflict';
        if(!t.invalid) await acknowledge(io,id,'conflict');
      } else result.errors++;
    }
  }
  return result;
}
module.exports={inspect,run,Transaction,acknowledge,receipt,record};
