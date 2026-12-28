'use strict';
// Desktop side only. A snapshot is a dated observation, never a replacement for a version receipt.
const path=require('node:path'),fs=require('node:fs/promises'),http=require('node:http');
const {homedir}=require('node:os');
const {createHash}=require('node:crypto');
const REPORT='随心一写/设备状态/电脑.json';
const LIMIT=20000;
const role=name=>/huawei|华为|matepad|\bdby/i.test(name)?'huawei':
  /lenovo|联想|小新|xiaoxin|tb[-_ ]?[0-9]|y700|拯救者/i.test(name)?'lenovo':null;
const normal=s=>s.replace(/\\/g,'/');
const tag=name=>createHash('sha256').update(name,'utf8').digest('hex');
const counts=()=>({pdf:0,ink:0,study:0,other:0,cache:0});
function category(name) {
  const n=normal(name);
  if(n===REPORT)return null;
  if(n==='.obsidian/plugins/yigou-words/main.js'||/^随心一写\/插件包\/[^/]+\.sxplug$/.test(n))return 'study';
  if(/^\.obsidian\/plugins\/pdf-ink\/(?:tile-cache|previews)(?:\/|$)/.test(n))return 'cache';
  if(/\.pdf\.ink\.json$/i.test(n))return 'ink';
  if(/\.pdf$/i.test(n))return 'pdf';
  if(/^(随心一写\/学习收件\/|生物语文\/(?:学习数据|插件源码\/(?:atlas|src\/chem))\/|英语\/背单词\/data\/|数学\/(?:笔记|错题)\/|物理\/物理笔记\/)/.test(n))return 'study';
  return 'other';
}
function summarize(files,total) {
  if(!Array.isArray(files)||!Number.isSafeInteger(total)||total<0||total!==files.length||total>LIMIT)return null;
  const summary=counts(),seen=new Set();
  for(const f of files){
    if(!f||typeof f.name!=='string'||!f.name)return null;
    const n=normal(f.name);
    if(seen.has(n))return null;
    seen.add(n);
    const type=category(n);
    if(type)summary[type]++;
  }
  return summary;
}
function connection(config) {
  // Deliberately disallow arbitrary URLs, redirection, proxies and non-loopback access.
  const gui=config.querySelector('gui');
  if(!gui||gui.getAttribute('enabled')==='false'||gui.getAttribute('tls')==='true')throw Error('本机同步接口未启用');
  const match=/^127\.0\.0\.1:(\d{1,5})$/.exec(gui.querySelector('address')?.textContent?.trim());
  const key=gui.querySelector('apikey')?.textContent?.trim();
  if(!match||!key||!Number(match[1])||Number(match[1])>65535)throw Error('仅支持本机同步接口');
  return (route,params={})=>new Promise((resolve,reject)=>{
    if(!['system/connections','stats/device','db/status','db/completion','db/need','db/remoteneed','db/file'].includes(route))
      return reject(Error('未知状态查询'));
    const req=http.get({hostname:'127.0.0.1',port:Number(match[1]),path:'/rest/'+route+'?'+new URLSearchParams(params),
      headers:{'X-API-Key':key},agent:false},res=>{
      if(res.statusCode!==200){res.resume();reject(Error('同步状态暂不可用'));return;}
      const bytes=[];let length=0;
      res.on('error',reject);
      res.on('data',data=>{
        length+=data.length;
        if(length>24*1024*1024){res.destroy(Error('队列过长'));return;}
        bytes.push(data);
      });
      res.on('end',()=>{try{resolve(JSON.parse(Buffer.concat(bytes).toString('utf8')));}catch(e){reject(e);}});
    });
    req.on('error',reject);req.setTimeout(6000,()=>req.destroy(Error('查询超时')));
  });
}
async function configFor(vault) {
  const config=path.join(homedir(),'Syncthing','home','config.xml');
  const stat=await fs.lstat(config);
  if(!stat.isFile()||stat.size>4*1024*1024)throw Error('找不到本机配置');
  const xml=await fs.readFile(config,'utf8');
  if(/<!DOCTYPE|<!ENTITY/i.test(xml))throw Error('配置格式不符');
  const doc=new DOMParser().parseFromString(xml,'application/xml');
  const root=doc.documentElement;
  if(root.nodeName!=='configuration')throw Error('配置格式不符');
  const resolve=p=>path.resolve(p).toLowerCase();
  const folders=[...root.children].filter(el=>el.nodeName==='folder'&&el.getAttribute('path')&&
    resolve(el.getAttribute('path'))===resolve(vault));
  if(folders.length!==1||!folders[0].getAttribute('id'))throw Error('此库不在同步目录');
  const f=folders[0], shared=new Set([...f.querySelectorAll('device')].map(d=>d.getAttribute('id')));
  const peers={};
  for(const d of [...root.children].filter(el=>el.nodeName==='device')){
    const id=d.getAttribute('id'),name=role(d.getAttribute('name')||'');
    if(!id||!name||!shared.has(id))continue;
    if(Object.hasOwn(peers,name)){peers[name]=null;continue;}
    peers[name]=id;
  }
  return {folder:f.getAttribute('id'),get:connection(root),peers,paused:f.querySelector('paused')?.textContent==='true'};
}
function row(state,seen,queue) {
  return {state,seen:Number.isSafeInteger(seen)&&seen>0?seen:0,queue};
}
async function collect({folder,get,peers,paused},now=Date.now()){
  const [s,c,stats]=await Promise.all([get('db/status',{folder}),get('system/connections'),get('stats/device')]);
  const report={schema:1,at:now};
  const busy=s.state!=='idle';
  let pc=paused?'paused':s.errors||s.pullErrors||s.invalid?'error':busy?'busy':'online';
  let queue=null;
  if(s.needTotalItems===0)queue=counts();
  else if(s.needTotalItems>0&&s.needTotalItems<=LIMIT){
    const need=await get('db/need',{folder,page:1,perpage:LIMIT});
    queue=summarize([...(need.progress||[]),...(need.queued||[]),...(need.rest||[])],s.needTotalItems);
  }
  report.pc=row(pc,now,queue);
  for(const label of ['huawei','lenovo']){
    const key=peers[label], peer=key&&c.connections?.[key];
    if(!peer){report[label]=row('unknown',0,null);continue;}
    const seen=peer.connected?now:Date.parse(stats[key]?.lastSeen||'');
    let state=peer.paused?'paused':!peer.connected?'offline':busy?'busy':'online';
    let summary=null;
    try {
      const d=await get('db/completion',{folder,device:key});
      if(state==='online'&&d.remoteState!=='valid')state='busy';
      if(d.needItems===0&&d.needBytes===0)summary=counts();
      else if(d.needItems>0&&d.needItems<=LIMIT){
        const pending=await get('db/remoteneed',{folder,device:key,page:1,perpage:LIMIT});
        summary=summarize(pending.files,d.needItems);
      }
    }catch{/* Unavailable queue is never interpreted as zero. */}
    report[label]=row(state,seen,summary);
  }
  return report;
}

// Exact submissions are checked individually. No absolute paths, device IDs, addresses,
// key material, document names, or answers are exported in this file.
async function evidence(source,report,io,cache=new Map()){
  const dir='随心一写/学习收件/提交';
  const names=(await io.list(dir)).filter(n=>/^[a-f0-9]{64}\.json$/.test(n));
  const present=new Set(names);
  for(const old of cache.keys())if(!present.has(old))cache.delete(old);
  const rows=[];
  for(const name of names){
    // Submission names are immutable content hashes. Re-check the selected files below.
    const stamp=cache.get(name)||await io.stamp(dir+'/'+name);
    if(stamp)cache.set(name,stamp);
    if(stamp)rows.push({name,mtime:BigInt(stamp.split('/')[1])});
  }
  rows.sort((a,b)=>a.mtime>b.mtime?-1:a.mtime<b.mtime?1:0);
  report.events=[];
  for(const {name} of rows.slice(0,8)){
    const rel=dir+'/'+name;
    const raw=await io.read(rel);
    if(!raw||tag(raw)!==name.slice(0,64))continue;
    const data=await source.get('db/file',{folder:source.folder,file:rel});
    const a=data.local,b=data.global;
    if(!a||!b||a.deleted||a.invalid||a.ignored||b.deleted||b.invalid||b.ignored||
        !a.blocksHash||a.blocksHash!==b.blocksHash||a.size!==Buffer.byteLength(raw))continue;
    const ids=new Set((data.availability||[]).filter(f=>!f.fromTemporary).map(f=>f.id));
    report.events.push({digest:name.slice(0,64),huawei:!!source.peers.huawei&&ids.has(source.peers.huawei),
      lenovo:!!source.peers.lenovo&&ids.has(source.peers.lenovo)});
  }
}

class DeviceReports {
  constructor(io,source=configFor){this.io=io;this.source=source;this.stopped=false;this.last='';this.published=0;this.stamps=new Map();}
  start(){this.wake(1000);}
  stop(){this.stopped=true;clearTimeout(this.timer);}
  wake(delay){
    if(this.stopped)return;
    clearTimeout(this.timer);this.timer=setTimeout(()=>void this.refresh(),delay);
  }
  async refresh(){
    if(this.stopped||this.busy)return;
    this.busy=true;
    try{
      const source=await this.source(this.io.base);
      const data=await collect(source);
      try{await evidence(source,data,this.io,this.stamps);}catch{delete data.events;}
      if(this.stopped||!this.io.active())return;
      const key=JSON.stringify(data,(k,v)=>k==='at'||k==='seen'?undefined:v);
      if(this.last===key&&Date.now()-this.published<90000)return;
      const raw=JSON.stringify(data);
      const previous=await this.io.read(REPORT);
      if(previous!=null&&JSON.parse(previous).schema!==1)return;
      if(this.stopped||!this.io.active())return;
      if(previous==null)await this.io.put(REPORT,raw,()=>!this.stopped);
      else await this.io.replace(REPORT,previous,raw);
      if(await this.io.read(REPORT)===raw){this.last=key;this.published=data.at;}
    }catch{/* Keep the dated snapshot if the host is unavailable. */}
    finally{this.busy=false;this.wake(20000);}
  }
}
module.exports={REPORT,category,summarize,role,collect,evidence,DeviceReports,configFor};
