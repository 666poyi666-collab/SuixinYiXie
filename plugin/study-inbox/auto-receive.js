'use strict';
const {ROOT,OUT,ACK,check,hash,validate}=require('./protocol');
const {summary}=require('./adapters');
const {acknowledge,receipt,record}=require('./receiver');

const COPY=ROOT+'/已收';
const dirs=[OUT,ACK,COPY];
const patterns=new Map([
  [OUT,/^([a-f0-9]{64})\.json$/],
  [ACK,/^([a-f0-9]{64})\.(received|applied|conflict)\.json$/],
  [COPY,/^([a-f0-9]{64})\.md$/]
]);
const metadata=/^(?:desktop\.ini|Thumbs\.db|\.DS_Store)$/i;
const source=id=>OUT+'/'+id+'.json';
const copy=id=>COPY+'/'+id+'.md';

// Cache only immutable file metadata, never the original ink, titles or note bodies.
// The automatic path has no access to the importer or any subject file.
class AutoReceiver {
  constructor(io,exclusive,{delay=1500,interval=180000}={}) {
    this.io=io; this.exclusive=exclusive; this.delay=delay; this.interval=interval;
    this.cache=new Map(); this.dirty=new Set(); this.epoch=0;
    this.full=true; this.alive=false; this.running=false;
    this.own=new Set(); this.unstable=new Set();
  }
  start() {
    if(this.alive) return;
    this.alive=true;
    this.poll=setInterval(()=>{ if(!this.running) this.notify(); },this.interval);
    this.notify();
  }
  stop() {
    this.alive=false; this.epoch++;
    clearTimeout(this.timer); clearInterval(this.poll);
    this.unwatch?.(); this.unwatch=null;
    this.dirty.clear(); this.cache.clear(); this.unstable.clear();
  }
  schedule() {
    if(!this.alive) return;
    clearTimeout(this.timer);
    this.timer=setTimeout(()=>void this.flush(),this.delay);
  }
  notify(path) {
    if(!this.alive||this.own.has(path)) return;
    if(path) this.dirty.add(path);
    else this.full=true;
    this.epoch++;
    this.schedule();
  }
  async flush() {
    if(!this.alive||this.running) return;
    clearTimeout(this.timer);
    this.running=true;
    const generation=this.epoch;
    const active=()=>this.alive&&generation===this.epoch;
    try {
      const acquired=await this.exclusive(async()=>{
        if(!active()) return;
        const changes=new Set(this.dirty);
        if(this.full) {
          if(this.io.watch) {
            const off=await this.io.watch(dirs,path=>this.notify(path));
            if(!active()) { off(); this.full=true; return; }
            this.unwatch?.(); this.unwatch=off;
          }
          for(const dir of dirs) {
            const names=new Set(await this.io.list(dir));
            for(const path of this.cache.keys()) if(path.startsWith(dir+'/')&&!names.has(path.slice(dir.length+1)))
              changes.add(path);
            for(const name of names) if(!metadata.test(name)) changes.add(dir+'/'+name);
          }
          for(const path of this.unstable) changes.add(path);
          if(!active()) return;
          // If an event interrupts this pass, every unchecked sibling must survive for the retry.
          for(const path of changes) this.dirty.add(path);
          this.full=false;
        }
        for(const path of changes) {
          if(!active()) return;
          try {
            await this.index(path,active);
            if(active()) this.unstable.delete(path);
          } catch {
            if(active()) this.unstable.add(path);
          }
          if(active()) this.dirty.delete(path);
        }
        if(!active()||this.unstable.size) return;
        const queue=this.pending();
        for(const id of queue) {
          if(!active()) break;
          await this.receive(id,active);
        }
      });
      if(!acquired) this.schedule();
    } catch {
      // Sync may be incomplete. No notice, automatic conflict receipt, repair or import.
      // A subsequent file change or the slow reconciliation timer can retry.
      // The invalid state is still in the index. Only a change can unblock it.
    } finally {
      this.running=false;
      if(!active()) this.schedule();
    }
  }
  async index(path,active) {
    const slash=path.lastIndexOf('/'),dir=path.slice(0,slash),name=path.slice(slash+1);
    if(metadata.test(name)) return;
    const prior=this.cache.get(path),stamp=await this.io.stamp(path);
    if(stamp===null) { check(!prior,'已校验文件暂不可见'); return; }
    const match=patterns.get(dir)?.exec(name);
    check(match,'有临时文件、同步冲突或未知文件');
    if(prior?.stamp===stamp) return;
    const [,id,status]=match;
    const raw=await this.io.read(path);
    check(active()&&raw!=null&&stamp===await this.io.stamp(path),'同步仍在写入');
    const item={stamp,id,dir,status,version:hash(raw)};
    check(!prior||prior.version===item.version,'已确认文件发生变更');
    if(dir===OUT) {
      const e=validate(raw,id);
      item.key=hash(e.type+'/'+e.target);
      item.parent=e.previous;
      item.time=Date.parse(e.at);
      item.summary=hash(summary(e,id));
    } else if(dir===ACK) receipt(raw,id,status);
    if(active()) this.cache.set(path,item);
  }
  pending() {
    const tasks=new Map(),siblings=new Set();
    for(const item of this.cache.values()) if(item.dir===OUT) {
      const {id,key,parent}=item, pair=key+'/'+parent;
      check(!siblings.has(pair),'同一练习有分叉');
      siblings.add(pair); tasks.set(id,{...item});
    }
    for(const item of this.cache.values()) if(item.dir!==OUT) {
      const task=tasks.get(item.id);
      check(task,'回执或副本缺少提交');
      if(item.dir===COPY) { check(item.version===task.summary,'收件副本不一致'); task.copy=true; }
      else task[item.status]=true;
    }
    const queue=[],seen=new Set();
    for(const task of tasks.values()) {
      const chain=[];
      let current=task;
      while(current&&!seen.has(current.id)) {
        seen.add(current.id); chain.push(current);
        check(!current.conflict||current.applied,'存在待核对的冲突');
        check((!current.received||current.copy)&&(!current.applied||current.received),'回执不完整');
        if(!current.parent) break;
        const parent=tasks.get(current.parent);
        check(parent&&parent.key===current.key&&parent.time<=current.time&&
              (!current.received||parent.received)&&(!current.applied||parent.applied),'前序无效');
        current=parent;
      }
      for(const t of chain.reverse()) if(!t.received) queue.push(t.id);
    }
    return queue;
  }
  async receive(id,active) {
    const file=source(id),md=copy(id),ack=record(id,'received');
    const e=validate(await this.io.read(file),id);
    const body=summary(e,id);
    const checkInput=async()=>{
      check(await this.io.stamp(file)===this.cache.get(file)?.stamp,'提交已变化');
      for(const status of ['applied','conflict','received']) check(await this.io.stamp(record(id,status))===null);
      check(active());
    };
    await checkInput();
    const old=await this.io.read(md);
    check(active()&&(old===null||old===body));
    this.own.add(md); this.own.add(ack);
    try {
      if(old===null) await this.io.put(md,body,active);
      check(active()&&await this.io.read(md)===body);
      await this.index(md,active);
      await checkInput();
      await acknowledge(this.io,id,'received',active);
      check(active());
      await this.index(ack,active);
      check(this.cache.has(ack));
    } finally {
      this.own.delete(md); this.own.delete(ack);
      if(this.alive&&!active()) { this.dirty.add(md); this.dirty.add(ack); }
    }
  }
}
module.exports={AutoReceiver};
