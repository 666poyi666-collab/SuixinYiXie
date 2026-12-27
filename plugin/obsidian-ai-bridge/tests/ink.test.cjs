const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs/promises");
const path = require("node:path");
const os = require("node:os");
const { createHash } = require("node:crypto");
const { transformSync } = require("esbuild");

// Compile just the pure review modules, without booting an Obsidian instance.
const built = new Map();
function load(name) {
  if (built.has(name)) return built.get(name);
  const input = require("node:fs").readFileSync(path.join(__dirname,"../src",name+".ts"),"utf8");
  const output = transformSync(input,{loader:"ts",format:"cjs",target:"es2022"});
  const mod = {exports:{}};
  const local = id => id.startsWith("./") ? load(id.slice(2)) : require(id);
  new Function("module","exports","require",output.code)(mod,mod.exports,local);
  built.set(name,mod.exports);
  return mod.exports;
}
const {ReviewQueue,reviewError} = load("ink-review");
const {reviewPath} = load("path-resolution");
const {regionInfo} = load("ink-region");
const line = (id="one",y=.2) => ({id,p:[[.1,y,.5,0],[.9,y,.6,20]],t:"pen",c:"#111111",w:2});
const doc = (...strokes) => ({version:3,pages:{1:strokes},saved:{}});
const rejects = (work,code) => assert.rejects(work,e=>e.inkCode===code && !("strokeCount" in e));
async function setup(t, value=doc(line())) {
  const tmp=await fs.mkdtemp(path.join(os.tmpdir(),"sxxy-ink-"));
  t.after(async()=>{
    if (path.dirname(tmp)===path.resolve(os.tmpdir()) && /^sxxy-ink-\w{6}$/.test(path.basename(tmp)))
      await fs.rm(tmp,{recursive:true,force:true});
  });
  const file={path:"dir/a.pdf",name:"a.pdf",extension:"pdf"};
  const main=path.join(tmp,file.path), side=main+".ink.json";
  await fs.mkdir(path.dirname(main));
  await fs.writeFile(main,"synthetic");
  const write = d=>fs.writeFile(side,typeof d==="string"?d:JSON.stringify(d));
  if (value!==null) await write(value);
  const ink={
    pendingDrafts:new Map(),diskVersions:new WeakMap(),recoveredDocs:new WeakSet(),
    async renderForReview({page,path}) {
      assert.equal(this.file,null);
      const d=await this.loadDoc();
      const rows=d.pages[page];
      return {page,path,pageCount:4,strokeCount:rows.length,overlayStrokeCount:rows.length,
        base64:Buffer.from(JSON.stringify(rows)).toString("base64"),source:"pdf-ink-native-review"};
    }
  };
  const entries=[];
  const host={app:{plugins:{getPlugin:()=>ink},vault:{
    adapter:{getFullPath:x=>path.resolve(tmp,x)},getFiles:()=>[file,...entries]}},
    isSensitivePath:p=>p.includes(".obsidian")};
  const queue=new ReviewQueue();
  const read=(options={})=>queue.render(host,file,{path:file.path,page:1,...options});
  return {ink,host,entries,main,side,file,read,write};
}
test("basename ambiguity, root marker, exact folder and no private candidates",async t=>{
  const {host,entries}=await setup(t);
  assert.equal(reviewPath(host,"a.pdf"),"dir/a.pdf");
  entries.push({name:"a.pdf",path:"a.pdf"},{name:"a.pdf",path:".obsidian/a.pdf"});
  assert.throws(()=>reviewPath(host,"a.pdf"),e=>{
    assert.deepEqual(reviewError(e).candidates,["dir/a.pdf","./a.pdf"]);return true;
  });
  assert.equal(reviewPath(host,"./a.pdf"),"a.pdf");
  assert.equal(reviewPath(host,"dir\\a.pdf"),"dir/a.pdf");
  assert.equal(reviewPath(host,"other/a.pdf"),"other/a.pdf");
  for (const bad of ["../a.pdf",".obsidian/a.pdf","dir/../a.pdf"]) assert.throws(()=>reviewPath(host,bad));
});
test("distinct missing, empty and malformed pages; never use cachedRead",async t=>{
  const {read,write}=await setup(t,null);
  const absent=(await read()).inkInfo;
  assert.equal(absent.inkLoadStatus,"no_sidecar");assert.equal(absent.persistedStrokeCount,null);
  await write(doc());
  assert.equal((await read()).inkInfo.inkLoadStatus,"empty_page");
  await write('{"version":3');
  await rejects(read(),"ink_invalid");
  await write({version:3,pages:{1:[{p:[[null,0]]}]}});
  await rejects(read(),"ink_invalid");
});
test("cold and warm page hashes, same-length edits, deletion, untouched other pages",async t=>{
  const {read,write,side}=await setup(t,doc(line("length")));
  const saved=await fs.stat(side), a=(await read()).inkInfo, b=(await read()).inkInfo;
  assert.equal(b.cacheHit,true);assert.equal(a.pageInkHash,b.pageInkHash);
  assert.equal(a.pageInkHash,createHash("sha256").update(JSON.stringify([line("length")])).digest("hex").slice(0,24));
  await write(doc(line("length",.7)));await fs.utimes(side,saved.atime,saved.mtime);
  const c=(await read()).inkInfo;
  assert.notEqual(b.pageInkHash,c.pageInkHash);
  assert.equal(c.renderedStrokeCount,1);
  await write({version:3,pages:{2:[line()]},saved:{1:{strokes:{length:"historic"}}}});
  assert.equal((await read()).strokeCount,0);
  assert.equal((await read({page:2})).strokeCount,1);
});
test("live changes include unsaved erasures, pending switched document, clean stale canvas",async t=>{
  const {ink,read,file}=await setup(t);
  Object.assign(ink,{file,loadedPath:file.path,doc:doc(),dirty:true});
  const a=await read();
  assert.equal(a.inkInfo.inkSource,"live");assert.equal(a.strokeCount,0);assert.equal(a.inkInfo.persistedStrokeCount,1);
  ink.dirty=false;
  assert.equal((await read()).strokeCount,1);
  ink.file=undefined;
  ink.pendingDrafts.set(file.path,{doc:doc(line(),line("two"))});
  assert.equal((await read()).inkInfo.inkSource,"pending");
  assert.equal((await read()).strokeCount,2);
  ink.pendingDrafts.set(file.path,{failed:true});
  await rejects(read(),"ink_conflict");
});
test("no stale result after concurrent same-page replacement during rendering",async t=>{
  const {ink,read,write}=await setup(t);
  const raw=ink.renderForReview;
  let i=0;
  ink.renderForReview=async function(args){
    const result=await raw.call(this,args);
    if (!i++) await write(doc(line(),line("update")));
    return result;
  };
  const r=await read();
  assert.equal(r.strokeCount,2);assert.equal(r.inkInfo.attempts,2);
});
test("new sync request during a read blocks stale success, matched and unknown stay distinct",async t=>{
  const {ink,read,file,write}=await setup(t);
  let entries=[];
  ink.reviewSync={desktop:true,directory:"sync",adapter:{list:async()=>({files:["sync/"+"f".repeat(24)+".request.json"]})},
    read:async()=>({entries})};
  const rev="d".repeat(32);
  assert.equal((await read()).inkInfo.inkSyncStatus,"unknown");
  const raw=ink.renderForReview;
  ink.renderForReview=async function(args){
    const r=await raw.call(this,args);
    entries=[{path:file.path,savedAt:Date.now()+20000,revision:rev,page:1}];
    return r;
  };
  await rejects(read(),"ink_sync_pending");
  await write({...doc(line()),reviewRevision:rev});
  assert.equal((await read()).inkInfo.inkSyncStatus,"matched");
});
test("unconfirmed copies, orphaned backups, write in progress and partial renders never return a blank",async t=>{
  const {ink,main,read,write,side}=await setup(t,null);
  await fs.writeFile(side+".pdf-ink-backup.log","{}");
  await rejects(read(),"ink_unconfirmed");
  await write(doc(line()));
  const copy=main+".ink.sync-conflict-test.json";
  await fs.writeFile(copy,JSON.stringify(doc(line("new"))));
  await rejects(read(),"ink_conflict");
  await fs.writeFile(copy,JSON.stringify(doc(line())));
  assert.equal((await read()).inkInfo.verifiedCopyCount,1);
  ink.renderForReview=async()=>({page:1,strokeCount:1,overlayStrokeCount:0,base64:"AAAA"});
  await rejects(read(),"ink_partial");
  await fs.writeFile(side+".pdf-ink-writing.log","temporary");
  await rejects(read(),"ink_sync_pending");
});
test("page and file identity guard, failed PDF plugin",async t=>{
  const {ink,read}=await setup(t);
  await rejects(read({page:0}),"ink_page");
  await rejects(read({page:5}),"ink_page");
  const raw=ink.renderForReview;
  ink.renderForReview=async function(args){return {...await raw.call(this,args),path:"other.pdf"}};
  await rejects(read(),"ink_page");
  ink.unloading=true;
  await rejects(read(),"ink_unavailable");
});
test("region crossing, single point and adjacent area",()=>{
  const data=[line(),line("second",.6),{p:[[.5,.21]]}];
  const info=regionInfo(data,{x0:.4,y0:.1,x1:.6,y1:.25});
  assert.equal(info.inkRegion.strokeCount,2);assert.equal(info.inkRegion.dotCount,1);
  assert.equal(regionInfo(data,{x0:.2,y0:.7,x1:.8,y1:.9}).inkRegion.strokeCount,0);
  assert.throws(()=>regionInfo(data,{x0:1,y0:0,x1:.4,y1:.8}));
});
test("bounded queue rejects overload, drains and supports requests again",async t=>{
  const {read}=await setup(t);
  const batch=await Promise.allSettled(Array.from({length:7},()=>read()));
  assert.equal(batch.filter(x=>x.status==="fulfilled").length,6);
  assert.equal(batch[6].reason.inkCode,"ink_busy");
  assert.equal((await read()).strokeCount,1);
});


test("writing on another page stays readable; an unfinished stroke on this page waits",async t=>{
  const {ink,read,file}=await setup(t);
  Object.assign(ink,{file,loadedPath:file.path,doc:doc(line()),cur:{n:2}});
  assert.equal((await read()).strokeCount,1);
  ink.cur.n=1;
  await rejects(read(),"ink_sync_pending");
  ink.cur=null;
  ink.recoveredDocs.add(ink.doc);
  await rejects(read(),"ink_unconfirmed");
});
test("new external version while a desktop edit is dirty must not be silently replaced",async t=>{
  const {ink,read,file}=await setup(t);
  Object.assign(ink,{file,loadedPath:file.path,doc:doc(line("local")),dirty:true});
  ink.diskVersions.set(ink.doc,"earlier");
  await rejects(read(),"ink_conflict");
});
test("invalid active and saved data are not empty responses",async t=>{
  const {ink,read,file}=await setup(t);
  Object.assign(ink,{file,loadedPath:file.path,doc:doc(line()),readFailed:true});
  await rejects(read(),"ink_read_failed");
  ink.readFailed=false;
  ink.dirty=true;
  ink.doc.saved={1:{strokes:[]}};
  await rejects(read(),"ink_invalid");
});
