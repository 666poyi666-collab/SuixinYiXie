// Adapter for an isolated emulator export. Only the two generated replies leave this directory.
import { promises as fs } from "node:fs";
import path from "node:path";
import {createRequire} from "node:module";
import { fileURLToPath } from "node:url";
import assert from "node:assert/strict";
const require=createRequire(import.meta.url);
const root=fileURLToPath(new URL("../build/studio07/roundtrip/",import.meta.url));
const {PdfReviewSync}=require("../build/ink-parity/sync.cjs");
const directory=".obsidian/plugins/pdf-ink/review-sync";
const file=name=>{let fn=path.resolve(root,name);assert.ok(fn.startsWith(root));return fn;};
const adapter={
  exists:async p=>p===directory,
  list:async p=>({files:(await fs.readdir(file(p))).map(n=>p+"/"+n)}),
  read:p=>fs.readFile(file(p),"utf8"),
  stat:p=>fs.stat(file(p)).catch(()=>null),
  write:(p,v)=>{assert.match(p,/^\.obsidian\/plugins\/pdf-ink\/review-sync\/[0-9a-f]{24}\.(receipt|reply)\.json$/);return fs.writeFile(file(p),v);}
};
const vault={configDir:".obsidian",adapter,getAbstractFileByPath:p=>({extension:"pdf",path:p})};
const service=new PdfReviewSync({app:{vault},attachReviewBridge(){},
  reviewBridge:{server:{httpServer:{listening:true}}},
  inkPath:p=>p+".ink.json",
  loadDoc:async({path:p})=>JSON.parse(await adapter.read(p+".ink.json"))},true);
clearTimeout(service.timer);
try {
  await service.confirmDesktop();
  const inputs=await adapter.list(directory);
  for(const name of inputs.files.filter(f=>f.endsWith(".check.json")||f.endsWith(".request.json"))){
    const src=await service.read(name);
    const dest=await service.read(name.replace(".check.",".reply.").replace(".request.",".receipt."));
    if(src.entries){
      assert.equal(src.entries.length,dest.entries.length);
      for(const entry of src.entries){
        const ack=dest.entries.find(x=>x.path===entry.path);assert.equal(ack.revision,entry.revision);
        assert.equal(ack.page,entry.page);assert.equal(ack.state,"ready");
      }
      console.log("Version receipts matched",src.entries.length);
    }else{
      assert.equal(src.request,dest.request);assert.equal(src.sentAt,dest.sentAt);
      console.log("Isolated connection check matched");
    }
  }
}finally{service.release();}
