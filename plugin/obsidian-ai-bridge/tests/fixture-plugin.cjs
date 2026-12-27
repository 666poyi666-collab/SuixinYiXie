// Runs only in a new, generated vault. No control channel and no production writes.
const {Plugin} = require("obsidian");
const {createHash} = require("node:crypto");
const pause = ms => new Promise(r => setTimeout(r,ms));
const check = (x,label) => {if (!x) throw Error(label)};
const digest = x => createHash("sha256").update(x).digest("hex").slice(0,16);
module.exports = class ReviewFixture extends Plugin {
  async onload() {
    const {vault,workspace} = this.app;
    const marker = ".obsidian/synthetic-review-only";
    if (vault.getName() !== "ReviewLab" || !await vault.adapter.exists(marker)
      || await vault.adapter.read(marker) !== "synthetic-only-v3") return;
    const out = {steps:[]};
    const report = async (step,data) => {
      out.steps.push({step,...data});
      await vault.adapter.write(".obsidian/test-results.json",JSON.stringify(out));
    };
    await report("loaded");
    workspace.onLayoutReady(() => this.run(report).catch(e => report("FAILED",{
      error:String(e.message).replace(/https?:\/\/\S+/g,"[endpoint]").slice(0,240),
      line:String(e.stack).split("\n")[1]?.slice(-80)})));
  }
  async run(report) {
    const {vault,workspace,plugins} = this.app;
    const until = async (fn,label) => {
      for (let i=0;i<200;i++) {if (fn()) return;await pause(80)}
      throw Error("timeout "+label);
    };
    await until(()=>plugins.getPlugin("obsidian-ai-bridge")?.server?.port && plugins.getPlugin("pdf-ink"),"plugins");
    const b=plugins.getPlugin("obsidian-ai-bridge"), ink=plugins.getPlugin("pdf-ink");
    check(!b.settings.publicUrl && !b.settings.tunnelEnabled,"isolated settings");
    await report("plugins",{bridge:b.manifest.version,ink:ink.manifest.version});
    let id=0;
    const rpc=async(name,args,expectedError) => {
      const r=await fetch("http://127.0.0.1:"+b.server.port+"/mcp",{
        method:"POST",headers:{"Content-Type":"application/json",Accept:"application/json, text/event-stream",
          "X-MCP-Token":b.settings.token},
        body:JSON.stringify({jsonrpc:"2.0",id:++id,method:"tools/call",params:{name,arguments:args}})
      });
      check(r.ok,"HTTP "+r.status);
      const result=(await r.json()).result;
      if (expectedError) {
        check(result?.isError && result.structuredContent?.code===expectedError &&
          !result.content.some(c=>c.type==="image"),"expected "+expectedError+" got "+result?.structuredContent?.code);
        return;
      }
      check(result && !result.isError,"MCP "+name+" "+(result?.structuredContent?.code??"error"));
      const image=result.content.find(c=>c.type==="image");
      const meta=result._meta?.pageInfo ?? result.structuredContent ?? JSON.parse(result.content.find(c=>c.type==="text")?.text??"{}");
      check(image?.data,"no image");
      if (name==="render_page_card" && image.data.length>1024*1024)
        check(!result._meta.pageImage,"unexpected duplicate payload");
      const info=meta.render??meta;
      return {image:digest(image.data),hash:info.pageInkHash,source:info.inkSource,load:info.inkLoadStatus,
        count:info.strokeCount,rendered:info.renderedStrokeCount,live:info.liveStrokeCount,
        disk:info.persistedStrokeCount,elapsed:info.elapsedMs,region:info.inkRegion,
        page:info.page,doc:info.documentId};
    };
    const sample="books/lab.pdf", leaf=workspace.getLeaf(false);
    const fixture=vault.getAbstractFileByPath(sample);
    check(fixture,"missing fixture");
    await leaf.openFile(fixture,{active:true,eState:{subpath:"#page=1"}});
    await until(()=>ink.loadedPath===sample && ink.doc?.pages?.[2]?.length===1,"open fixture");
    const args={path:sample,page:2,width:800};
    const all=async(options,count) => {
      const modes=["render_page","render_page_image","render_page_card"];
      const results=await Promise.all(modes.map(mode=>rpc(mode,options)));
      check(results.every(r=>r.count===count && r.rendered===count && r.hash===results[0].hash &&
        r.image===results[0].image && r.page===options.page && r.doc===results[0].doc),"three entrypoints "+options.path+" "+options.page);
      return results[0];
    };
    const active=await rpc("get_active_view",{width:800});
    check(active.page===1 && active.count===1,"active page");
    const one=await all(args,1);
    const direct=await b.renderPage(args), snapshot=await b.renderReviewedPage(args);
    check(digest(direct.base64)===one.image && direct.base64===snapshot.base64,"direct render defaults");
    const response=await fetch(b.imageUrl(sample,2,800,"jpeg",0.82));
    check(response.ok && response.headers.get("X-Obsidian-Ink-Hash")===one.hash &&
      digest(Buffer.from(await response.arrayBuffer()).toString("base64"))===one.image,"image endpoint");
    await report("non-current",one);
    const old=ink.doc.pages[2][0];
    const fresh={...old,id:"test-new",p:[[.67,.65,.6,0],[.86,.7,.8,20]],c:"#cc2244"};
    ink.doc.pages[2]=[old,fresh];
    ink.dirty=true;
    const live=await all(args,2);
    check(live.source==="live" && live.disk===1 && live.live===2 && live.image!==one.image,"dirty state");
    await report("live",live);
    const commit=async rows=>{
      ink.doc.pages[2]=rows;
      ink.saveSoon(2);
      clearTimeout(ink.saveTimer);
      await ink.save();
      await until(()=>!ink.dirty && !ink.pendingDrafts.has(sample),"save");
    };
    await commit([old,fresh]);
    const saved=await all(args,2);
    check(live.image===saved.image && saved.source==="sidecar","saved vs live");
    await report("saved",saved);
    const changed={...fresh,p:[[.22,.33,.6,0],[.46,.32,.8,20]]};
    await commit([old,changed]);
    const edit=await all(args,2);
    check(edit.hash!==saved.hash && edit.image!==saved.image,"same count edit");
    await report("changed",edit);
    await commit([old]);
    const erased=await all(args,1);
    check(erased.image===one.image && erased.hash===one.hash,"erased");
    await report("erased",erased);
    const blank=await all({...args,page:3},0);
    check(blank.load==="empty_page","blank");
    await rpc("render_page",{...args,path:"lab.pdf"},"ink_ambiguous");
    check((await all({...args,path:"./lab.pdf"},0)).load==="no_sidecar","explicit root");
    await rpc("render_page",{...args,page:12},"ink_page");
    for (const mode of ["render_page","render_page_image","render_page_card"]) {
      await rpc(mode,{...args,path:"broken.pdf"},"ink_invalid");
      await rpc(mode,{...args,path:"pending.pdf"},"ink_sync_pending");
    }
    await report("errors-and-empty");
    for (const [path,page,count,box] of [
      ["books/maths.pdf",257,240],["books/maths.pdf",258,293,{x0:.065,y0:.058,x1:.97,y1:.18}],
      ["books/maths.pdf",258,293,{x0:.06,y0:.347,x1:.98,y1:.503}],
      ["books/exercises.pdf",5,65,{x0:.05,y0:.565,x1:.94,y1:.94}],
      ["books/exercises.pdf",6,48,{x0:.06,y0:.095,x1:.98,y1:.44}]
    ]) {
      if (!vault.getAbstractFileByPath(path)) continue;
      const r=await all({path,page,width:1200,inkRegion:box},count);
      await report("closed-"+page,r);
    }
    if (vault.getAbstractFileByPath("books/maths.pdf")) {
      const big = {path:"books/maths.pdf",page:258,format:"png",width:1600};
      const large=await all(big,293);
      await report("large-png",large);
      const timings=[];
      for (let i=0;i<6;i++) {
        const result=await all({path:"books/maths.pdf",page:258,width:1200},293);
        timings.push(result.elapsed);
      }
      await report("repeat-18",{timings});
    }
    if (vault.getAbstractFileByPath("large.pdf")) {
      const data=JSON.parse(await vault.adapter.read(".obsidian/large-expected.json"));
      const r=await all({path:"large.pdf",page:1,width:900},data.count);
      await report("large-sidecar",{size:data.size,elapsed:r.elapsed,count:r.count});
    }
    const end=await rpc("get_active_view",{width:800});
    check(active.image===end.image && active.page===end.page && active.doc===end.doc,"view changed");
    await report("PASS",{calls:id});
  }
};
