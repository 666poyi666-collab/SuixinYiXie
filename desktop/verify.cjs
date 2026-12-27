// Build and test an isolated copy. Never writes to Obsidian or the desktop plugin project.
const fs=require("node:fs"),path=require("node:path"),assert=require("node:assert/strict");
const base=path.resolve(__dirname,"..");
// Keep both the standalone project layout and the original sibling layout usable.
const roots=process.env.HANDNOTE_PLUGINS_ROOT ? [path.resolve(process.env.HANDNOTE_PLUGINS_ROOT)]
  : ["../s/obsidian_plugins","../obsidian_plugins"].map(p=>path.resolve(base,p));
const root=roots.find(p=>fs.existsSync(path.join(p,"pdf-ink/src/ink-engine.js")) &&
  fs.existsSync(path.join(p,"handnote-linked/node_modules/esbuild")));
if(!root) throw Error("Set HANDNOTE_PLUGINS_ROOT to the local obsidian_plugins directory with pdf-ink and handnote-linked dependencies.");
const bundle=path.join(root,"pdf-ink"), lib=path.join(root,"handnote-linked/node_modules");
const esbuild=require(path.join(lib,"esbuild"));
const dir=path.join(base,"build/ink-parity");
const read=p=>fs.readFileSync(p,"utf8");
const code=read(path.join(bundle,"src/ink-engine.js"));
const replace=(s,before,after)=>{assert.equal(s.split(before).length,2,before);return s.replace(before,after);};
function patch() {
  let body=replace(code,"function buildGeometry(stroke, height) {",
    "function buildGeometry(stroke, height) {\n  if(matches(stroke))return sxxy(stroke,height);");
  // Only the tablet profile carries the new numeric opacity. Older tools and files are unchanged.
  body=replace(body,"export function opacity(stroke) {",
      'export function opacity(stroke) {\n  if(stroke.penProfile==="android" && stroke.input===2 && stroke.engine===2 && Number.isFinite(stroke.opacity) && stroke.opacity>=0 && stroke.opacity<=1)return stroke.opacity;');
  body=replace(body,"emitStroke(path, ink.xs, ink.ys, ink.rs);",
      "if(ink.sxxyOutline)paintOutline(path,ink.sxxyOutline);else emitStroke(path,ink.xs,ink.ys,ink.rs);");
  body=replace(body,"  emitStroke({","  const sink = {");
  body=replace(body,"  }, ink.xs, ink.ys, ink.rs);",
      "  };\n  if(ink.sxxyOutline)paintOutline(sink,ink.sxxyOutline);else emitStroke(sink,ink.xs,ink.ys,ink.rs);");
  return 'import {matches,sxxy,paintOutline} from '+JSON.stringify(path.join(__dirname,"sxxy-fountain.mjs"))+';\n'+body;
}
function pluginSource(file, enhanced) {
  if(!enhanced) return fs.readFileSync(file);
  if(file===path.join(bundle,"src/ink-engine.js")) return patch();
  if(file===path.join(bundle,"src/main.cjs")) {
    // AI Bridge 0.2+ owns the snapshot. Preserve the old wrapper only for
    // pre-0.2 bridges, and keep the tablet-note hint in both cases.
    const body=replace(read(file),"  async readDraft(path) {",
      "  parseReviewDraft(text) { return parseInkDraft(text, 4); }\n\n  async readDraft(path) {");
    return replace(body,"    bridge.renderPage = renderPage;",
      '    if (typeof bridge.renderReviewedPage !== "function") bridge.renderPage = renderPage;');
  }
  if(file===path.join(bundle,"src/pdf-review-sync.js")) {
    const body=read(file);
    const start=body.indexOf("  async confirmDesktop() {");
    const end=body.indexOf("  recentTabletNote()",start);
    assert.ok(start>0 && end>start);
    const handler='  async confirmDesktop() {\n'+
      '    const io=desktopIO(this,require("node:fs/promises"),require("node:path"));\n'+
      '    return confirmTablet(this,io,raw=>require("node:crypto").createHash("sha256").update(raw).digest("hex"));\n  }\n\n';
    return 'import {confirmTablet,desktopIO} from '+JSON.stringify(path.join(__dirname,"tablet-receipts.mjs"))+';\n'+
      body.slice(0,start)+handler+body.slice(end);
  }
  if(file===path.join(bundle,"src/pdf-review.js")) {
    return replace(read(file),"const marks = await readAiMarks(plugin.app.vault.adapter, aiMarkPath(file.path, page)).catch(() => []);",
      "const marks = await readAiMarks(plugin.app.vault.adapter, aiMarkPath(file.path, page));");
  }
  return fs.readFileSync(file);
}
function build(entry,target,enhanced) {
  const plugins=[{name:"local-source",setup(b){
    b.onResolve({filter:/.*/},({path:id,importer})=>{
      if(id==="obsidian"||id.startsWith("node:"))return {path:id,external:true};
      const src=path.isAbsolute(id)?id:id.startsWith(".")?path.resolve(path.dirname(importer),id):
        require.resolve(id,{paths:[path.dirname(importer),path.dirname(lib)]});
      for(const ext of ["",".ts",".js",".cjs",".mjs",".json","/index.js","/index.ts"]) {
        const file=src+ext;
        if(fs.statSync(file,{throwIfNoEntry:false})?.isFile())return {path:file,namespace:"local"};
      }
      throw Error("missing "+src);
    });
    b.onLoad({filter:/.*/,namespace:"local"},({path:file})=>({
      contents:pluginSource(file,enhanced),
      loader:file.endsWith(".ts")?"ts":file.endsWith(".json")?"json":"js"
    }));
  }}];
  return esbuild.build({entryPoints:[path.join(bundle,"src",entry)],outfile:target,plugins,bundle:true,
    platform:"browser",format:"cjs",target:"chrome104",nodePaths:[lib],external:["obsidian","node:*"],
    minify:entry==="main.cjs",legalComments:"eof"});
}
(async()=>{
  const samples=JSON.parse(read(path.join(dir,"input.json")));
  const orig=path.join(dir,"original.cjs"), test=path.join(dir,"test.cjs");
  await build("ink-engine.js",orig,false);await build("ink-engine.js",test,true);
  const old=require(orig), current=require(test);
  let max=0, values=0;
  function compare(a,b) {
    assert.equal(a.length,b.length);
    for(let i=0;i<a.length;i++) {
      const delta=Math.abs(a[i]-b[i]);assert.ok(delta<=1e-6,"geometry difference "+delta);
      max=Math.max(max,delta);values++;
    }
  }
  for(const {stroke,height,x,y,width,outline} of samples) {
    const g=current.geometry(stroke,height);
    compare(x,g.xs);compare(y,g.ys);compare(width,g.rs.map(r=>r*2));
    assert.equal(outline.length,g.sxxyOutline.length);
    outline.forEach((part,i)=>compare(part,g.sxxyOutline[i]));
    const {d}=current.inkAppearance(stroke,height);
    assert.ok(d.length>0&&!/NaN|Infinity/.test(d));
    const pdf=current.pdfInk(stroke,height,(x,y)=>[x,y]);assert.ok(pdf);
    for(const style of [{t:"ballpoint"},{penProfile:"desktop"},{penProfile:"huawei"},{t:"highlighter"}]) {
      const legacy={...stroke,...style};
      assert.deepEqual(current.inkAppearance(legacy,height),old.inkAppearance(legacy,height));
    }
  }
  for(const t of ["pen","shape","highlighter"]) {
    const stroke={engine:2,input:2,pressure:t==="pen",penProfile:"android",t,w:t==="highlighter"?12:1.5,
      c:"#2451E9",p:[[.13,.2,.5,0],[.67,.33,.5,32]],straight:t==="highlighter"};
    for(const opacity of [0,.05,.32,.75,1]) {
      const result=current.inkAppearance({...stroke,opacity},1414);
      assert.equal(result.alpha,opacity);assert.equal(result.fill,stroke.c);
      assert.ok(result.d&&!/NaN|Infinity/.test(result.d));
    }
    for(const opacity of [-1,1.2,"0.2",null,undefined]) {
      assert.equal(current.opacity({...stroke,opacity}),old.opacity(stroke));
    }
    assert.equal(current.opacity({...stroke,opacity:.4,penProfile:"desktop"}),old.opacity(stroke));
    if(t==="shape") {
      const g=current.geometry(stroke,1414);
      compare(g.xs,[130,670]);compare(g.ys,[282.8,466.62]);compare(g.rs,[.75,.75]);
    }
  }
  console.log("Checked tablet opacity, legacy defaults and two-point figure geometry");
  const local=process.env.HANDNOTE_TEST_DIR;
  if(local) for(const [tag,page] of [["math",258],["chem",1],["sx",5],["sx",6]]) {
    const file=path.join(local,tag+"-tablet.json");if(!fs.existsSync(file))continue;
    const strokes=JSON.parse(read(file)).pages[page];
    const legacy=strokes.filter(s=>s.penProfile!=="android");
    for(const stroke of legacy)
      assert.deepEqual(current.inkAppearance(stroke,1400),old.inkAppearance(stroke,1400));
    console.log(tag,"verified unchanged legacy appearances",legacy.length);
  }
  console.log({strokes:samples.length,values,max});
  await build("main.cjs",path.join(dir,"plugin/main.js"),true);
  await build("pdf-review.js",path.join(dir,"review.cjs"),true);
  await build("pdf-review-sync.js",path.join(dir,"sync.cjs"),true);
  const manifest=JSON.parse(read(path.join(bundle,"manifest.json")));
  assert.equal(manifest.version,"0.5.30","Recheck the PDF Ink base version before adapting it");
  fs.writeFileSync(path.join(dir,"plugin/manifest.json"),JSON.stringify({...manifest,version:"0.5.33"},null,2)+"\n");
  for(const name of ["review_render.py","HANDNOTE-LICENSE","PDF-LIB-LICENSE.md"])
    fs.copyFileSync(path.join(bundle,name),path.join(dir,"plugin",name));
})().catch(e=>{console.error(e);process.exitCode=1;});
