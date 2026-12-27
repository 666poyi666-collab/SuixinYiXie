import {replyToChecks} from "./tablet-check.mjs";

const REV=/^[a-f0-9]{32}$/, DEVICE=/^([a-f0-9]{24})\.request\.json$/;
const MAX=8, MAX_BYTES=96*1024*1024;
const usable=e=>typeof e?.path==="string" && e.path.length<=1024 && /\.pdf$/i.test(e.path) &&
  !/[\\:\x00-\x1f]/.test(e.path) && e.path.split("/").every(s=>s&&!s.startsWith(".")&&!/[. ]$/.test(s)) &&
  typeof e.revision==="string" && REV.test(e.revision) && Number.isSafeInteger(e.page) && e.page>0 &&
  Number.isSafeInteger(e.savedAt) && e.savedAt>0;
const same=(a,b)=>a.path===b.path&&a.page===b.page&&a.revision===b.revision&&a.savedAt===b.savedAt;
const validPages=p=>p && typeof p==="object" && !Array.isArray(p) &&
  Object.values(p).every(list=>Array.isArray(list)&&list.every(s=>Array.isArray(s?.p)));

// A native desktop vault can contain control files not indexed by Obsidian.
// Only inspect the fixed control directory and the sidecar of a known PDF.
export function desktopIO(service,fs,path) {
  const adapter=service.adapter, dir=service.directory;
  const root=adapter.getBasePath?.();
  if(!root)return adapter;
  const resolve=async name=>{
    const base=await fs.realpath(root);
    const file=path.resolve(base,name);
    const rel=path.relative(base,file);
    if(!rel||rel.startsWith(".."+path.sep)||rel===".."||path.isAbsolute(rel))throw Error("Invalid vault path");
    if(await fs.realpath(path.dirname(file))!==path.dirname(file))throw Error("Linked folder");
    const st=await fs.lstat(file).catch(e=>e.code==="ENOENT"?null:Promise.reject(e));
    if(st&&(st.isSymbolicLink()||!st.isFile()||st.nlink!==1))throw Error("Not a regular file");
    return {file,st};
  };
  return {
    async list(folder) {
      if(folder!==dir)throw Error("Invalid control directory");
      const {file}=await resolve(dir+"/index");
      return {files:(await fs.readdir(path.dirname(file))).map(n=>dir+"/"+n)};
    },
    async stat(name) {
      const {st}=await resolve(name);
      return st&&{size:st.size,mtime:st.mtimeMs,ctime:st.ctimeMs,ino:st.ino};
    },
    async read(name) {
      const {file,st}=await resolve(name);
      if(!st||st.size>(name.endsWith(".pdf.ink.json")?MAX_BYTES:32768))throw Error("Invalid file size");
      return fs.readFile(file,"utf8");
    },
    async write(name,value) {
      if(!name.startsWith(dir+"/")||!/^[0-9a-f]{24}\.(receipt|reply)\.json$/.test(name.slice(dir.length+1))
          ||new TextEncoder().encode(value).length>32768)throw Error("Invalid response");
      const {file}=await resolve(name);
      // Keep Obsidian's normal adapter informed of writes to its plugin folder.
      await adapter.write(name,value);
      if(await fs.readFile(file,"utf8")!==value)throw Error("Unconfirmed write");
    }
  };
}

const version=st=>st&&[st.size,st.mtime,st.ctime,st.ino].join(":");
async function inspect(service,io,entry,sha256) {
  const pdf=service.vault.getAbstractFileByPath(entry.path);
  if(pdf?.extension?.toLowerCase()!=="pdf"||pdf.path!==entry.path)return null;
  const name=entry.path+".ink.json";
  const stat=await io.stat(name);
  if(!stat||stat.size<=0||stat.size>MAX_BYTES)return null;
  const cache=service.verifiedFiles??=new Map();
  const cached=cache.get(name),key=version(stat);
  if(stat.mtime>0&&cached?.key===key&&Date.now()-cached.time<60000)return cached;
  const raw=await io.read(name);
  const data=service.ink.parseReviewDraft?await service.ink.parseReviewDraft(raw):JSON.parse(raw);
  if(data?.version!==3||data.transaction||!validPages(data.pages)||
      (data.scratch!==undefined&&!validPages(data.scratch))||!REV.test(data.reviewRevision??"")||
      version(await io.stat(name))!==key)return null;
  const record={key,time:Date.now(),revision:data.reviewRevision,sha256:sha256(raw)};
  if(cache.size>=64)cache.delete(cache.keys().next().value);
  cache.set(name,record);
  return record;
}

export async function confirmTablet(service,io,sha256) {
  if(!service.live||!service.desktop)return;
  try{service.ink.attachReviewBridge();}catch{/* The bridge is optional. */}
  const bridge=service.ink.reviewBridge, ready=Boolean(bridge?.server?.httpServer?.listening);
  const {files}=await io.list(service.directory);
  const read=async name=>{
    const stat=await io.stat(name);
    if(!stat||stat.size>32768)return null;
    return JSON.parse(await io.read(name));
  };
  const controls=Object.create(service);
  controls.adapter=io;controls.read=read;
  controls.handledTabletChecks=service.handledTabletChecks??=new Map();
  await replyToChecks(controls,files,ready);
  let left=32;
  for(const path of files) {
    if(!service.live)return;
    const id=DEVICE.exec(path.split("/").at(-1))?.[1];
    if(!id||path!==service.path(id,"request"))continue;
    if(--left<0)break;
    try {
      const payload=await read(path);
      if(!Array.isArray(payload?.entries))continue;
      const receipt=service.path(id,"receipt");
      const old=await read(receipt).catch(()=>null);
      const previous=Array.isArray(old?.entries)?old.entries:[];
      const entries=[],observations=[];
      for(const e of payload.entries.slice(-MAX)) {
        if(!usable(e)||bridge?.isSensitivePath?.(e.path))continue;
        const disk=await inspect(service,io,e,sha256).catch(()=>null);
        if(!disk)continue;
        const ref={path:e.path,page:e.page,revision:e.revision,savedAt:e.savedAt};
        if(disk.revision!==e.revision) {
          // This says nothing about the missing revision. Never acknowledge it.
          observations.push({...ref,current:disk.revision,sha256:disk.sha256});
          continue;
        }
        const state=ready?"ready":"received";
        const known=previous.find(r=>r&&same(r,e)&&r.state===state&&Number.isSafeInteger(r.confirmedAt)&&r.confirmedAt>0);
        entries.push({...ref,state,confirmedAt:known?.confirmedAt??Date.now()});
      }
      if(!service.live)return;
      const result=observations.length?{entries,observations}:{entries};
      const raw=JSON.stringify(result);
      if((entries.length||observations.length)&&JSON.stringify(old)!==raw)await io.write(receipt,raw);
      service.receipts.set(id,entries);
    } catch { /* One inaccessible control file must not stop the other devices. */ }
  }
}
