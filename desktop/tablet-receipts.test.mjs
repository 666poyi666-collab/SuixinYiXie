import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs/promises";
import path from "node:path";
import os from "node:os";
import {createHash} from "node:crypto";
import {confirmTablet,desktopIO} from "./tablet-receipts.mjs";

const hash=text=>createHash("sha256").update(text).digest("hex");
const id="2".repeat(24), dir=".obsidian/plugins/pdf-ink/review-sync";
const first={path:"甲.pdf",page:1,revision:"a".repeat(32),savedAt:1100};
const second={...first,path:"乙.pdf",page:2,revision:"b".repeat(32)};
const doc=revision=>({version:3,pages:{1:[{p:[[0,0]]}]},reviewRevision:revision});
async function setup(t) {
  const root=await fs.mkdtemp(path.join(os.tmpdir(),"sxxy-receipt-"));
  t.after(()=>fs.rm(root,{recursive:true,force:true}));
  const file=(kind,device=id)=>dir+"/"+device+"."+kind+".json";
  const save=(name,obj)=>fs.writeFile(path.join(root,name),JSON.stringify(obj));
  const load=async kind=>JSON.parse(await fs.readFile(path.join(root,file(kind)),"utf8"));
  await fs.mkdir(path.join(root,dir),{recursive:true});
  let writes=0;
  const adapter={getBasePath:()=>root,write:async(name,value)=>{
    assert.match(name,/\/[a-f0-9]{24}\.(reply|receipt)\.json$/);
    ++writes;await fs.writeFile(path.join(root,name),value);
  }};
  const service={live:true,desktop:true,directory:dir,adapter,path:(d,k)=>file(k,d),receipts:new Map(),
    vault:{getAbstractFileByPath:name=>({path:name,extension:"pdf"})},ink:{attachReviewBridge(){}}};
  const io=desktopIO(service,fs,path);
  return {service,save,file,load,io,tick:()=>confirmTablet(service,io,hash),writes:()=>writes};
}
test("native folder: one exact stamp, a separate current digest for a changed file and an independent check",async t=>{
  const f=await setup(t);
  const active=doc("c".repeat(32));
  await f.save(f.file("request"),{entries:[first,second]});
  await f.save(f.file("check"),{schema:1,request:"e".repeat(32),sentAt:Date.now()});
  await f.save(first.path+".ink.json",doc(first.revision));
  await f.save(second.path+".ink.json",active);
  await f.tick();
  const ack=await f.load("receipt");
  assert.equal(ack.entries.length,1);
  assert.equal(ack.entries[0].revision,first.revision);
  assert.equal(ack.entries[0].state,"received");
  assert.deepEqual(ack.observations,[{...second,current:active.reviewRevision,sha256:hash(JSON.stringify(active))}]);
  assert.equal((await f.load("reply")).request,"e".repeat(32));
  assert.equal(f.service.receipts.get(id).length,1);
  await f.tick();assert.equal(f.writes(),2);
  f.service.ink.reviewBridge={server:{httpServer:{listening:true}}};
  await f.save(second.path+".ink.json",{...doc(second.revision),saved:{}});
  await f.tick();
  const both=await f.load("receipt");
  assert.equal(both.entries.length,2);
  assert.equal(both.entries[1].state,"ready");
  assert.equal(both.observations,undefined);
  await f.save(f.file("request"),{entries:[{...first,page:6,savedAt:1900}]});
  await f.tick();assert.equal((await f.load("receipt")).entries[0].page,6);
});
test("a partially written request, unsupported sidecar or missing bridge cannot block other receipts",async t=>{
  const f=await setup(t);
  await f.save(f.file("request","3".repeat(24)),null);
  await f.save(f.file("request"),{entries:[first,second]});
  f.service.ink.attachReviewBridge=()=>{throw Error("offline")};
  await f.save(first.path+".ink.json",{...doc(first.revision),transaction:true});
  await f.save(second.path+".ink.json",doc(second.revision));
  await f.tick();
  assert.deepEqual((await f.load("receipt")).entries.map(e=>e.path),[second.path]);
  assert.equal(f.service.receipts.get(id).length,1);
});
test("rejects unsafe paths, ambiguous payloads, unloaded or mobile processes",async t=>{
  const f=await setup(t);
  await f.save(first.path+".ink.json",doc(first.revision));
  await f.save(f.file("request"),{entries:["../甲.pdf","a/../甲.pdf","./甲.pdf","a\\甲.pdf","/甲.pdf","C:/甲.pdf",".trash/甲.pdf","甲.md"].map(path=>({...first,path}))});
  await f.tick();
  await f.save(f.file("request"),{entries:[first]});
  f.service.live=false;await f.tick();
  f.service.live=true;f.service.desktop=false;await f.tick();
  assert.equal(f.writes(),0);
  await assert.rejects(f.io.write("anything.pdf","{}"));
  await assert.rejects(f.io.stat("../anything.pdf"));
});
