import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { ToolHost } from "./types";
import { PAGE_HTML, PAGE_MIME } from "./page-card";
const REVIEW_URI="ui://obsidian/review-v1.html";

type Card = { path: string; label: string; section: string; name: string; body: string };
type Pad = {
  cardPath: string; path: string; readOnly: boolean; canvas: HTMLCanvasElement;
  strokes: unknown[]; _dirty: boolean; _active: unknown; _loaded: boolean;
  _lineEdit?: {drag?: unknown}; _cssW: number; _cssH: number;
};
type Panel = {
  _inkPad?: Pad; _switchingPreview?: boolean; _grading?: boolean;
  session?: {previous?: {draft?: Pad}};
  store: {cards: Card[]; root: string};
  inkAttemptFolder(card: Card): string;
  inkJsonPathFor(card: Card): string;
};
function reply(value: unknown, isError=false) {
  return {isError,content:[{type:"text" as const,text:JSON.stringify(value)}]};
}
function busy(pad?:Pad){return !!(pad?._active || pad?._lineEdit?.drag)}
function jpeg(canvas:HTMLCanvasElement, width:number){
  if(!canvas.width || !canvas.height) throw Error("画布未就绪");
  const out=document.createElement("canvas");
  const ratio=Math.min(width/canvas.width,2200/canvas.height,1);
  out.width=Math.max(1,Math.round(canvas.width*ratio));
  out.height=Math.max(1,Math.round(canvas.height*ratio));
  const ctx=out.getContext("2d")!;
  ctx.fillStyle="white";ctx.fillRect(0,0,out.width,out.height);ctx.drawImage(canvas,0,0,out.width,out.height);
  return {type:"image" as const,mimeType:"image/jpeg",data:out.toDataURL("image/jpeg",.92).split(",")[1]};
}

export function registerReviewTools(server:McpServer,host:ToolHost) {
  server.registerResource("Review handwriting", REVIEW_URI, {mimeType:PAGE_MIME}, async()=>({
    contents:[{uri:REVIEW_URI,mimeType:PAGE_MIME,text:PAGE_HTML,_meta:{ui:{csp:{connectDomains:[],resourceDomains:[]}}}}]
  }));
  const ws=host.app.workspace;
  const panels=()=>ws.getLeavesOfType("ybt-mistakes");
  const panel=()=>(panels().find(l=>l===ws.activeLeaf)??panels()[0])?.view as unknown as Panel|undefined;
  const safe=(path:string)=>!!path&&!host.isSensitivePath(path)&&!path.split(/[\\/]/).includes("..");
  server.registerTool("switch_obsidian_view",{
    title:"切换已打开的 Obsidian 标签",
    description:"Only when explicitly asked to switch, focus an existing PDF tab (exact vault path) or 错题复习 panel. No grading, navigation within a session or opening new files.",
    inputSchema:{target:z.enum(["pdf","review"]),path:z.string().max(1024).optional()},
    annotations:{readOnlyHint:false,destructiveHint:false,idempotentHint:true,openWorldHint:false}
  },async({target,path})=>{
    const pdfs=ws.getLeavesOfType("pdf").filter(l=>safe((l.view as any).file?.path));
    const candidates=target==="review"?panels():pdfs.filter(l=>!path||(l.view as any).file.path===path);
    const dest=candidates.find(l=>l===ws.activeLeaf)??(candidates.length===1?candidates[0]:null);
    if(!dest || (target==="pdf"&&!path&&pdfs.length>1))return reply({error:"请指定唯一的已打开标签",pdfs:pdfs.map(l=>(l.view as any).file.path),review:panels().length},true);
    if(dest!==ws.activeLeaf){
      const p=(host.app as any).plugins.getPlugin("pdf-ink");
      const v=panel();
      if(p?.cur||p?.savingPdf||p?.dirty||busy(v?._inkPad)||v?._inkPad?._dirty||v?._grading||v?._switchingPreview||document.querySelector(".modal-container"))
        return reply("正在书写、保存或处理弹窗，未切换",true);
      await ws.revealLeaf(dest);
      ws.setActiveLeaf(dest,{focus:true});
    }
    return reply({active:ws.activeLeaf===dest,type:dest.view.getViewType(),title:dest.view.getDisplayText()},ws.activeLeaf!==dest);
  });

  server.registerTool("render_review_ink",{
    title:"读取错题重做手写",
    description:"For 错题/重做 (not original PDF), read ink from the open review panel without switching. Omit label for displayed card. Supply label e.g. A1 and section e.g. 5.3 for live or newest saved attempt. Use the card's direct send button if pixels are unavailable.",
    inputSchema:{label:z.string().trim().min(1).max(120).optional(),section:z.string().trim().min(1).max(64).optional(),
      width:z.number().int().min(600).max(2000).optional()},
    annotations:{readOnlyHint:true,destructiveHint:false,idempotentHint:true,openWorldHint:false},
    _meta:{ui:{resourceUri:REVIEW_URI},"openai/outputTemplate":REVIEW_URI}
  },async({label,section,width})=>{
    try{
      const v=panel(),pad=v?._inkPad;
      if(!v||!pad||!pad._loaded||v._switchingPreview||!pad._cssW||!pad._cssH) return reply("请在 Obsidian 打开错题学习画布并等待加载",true);
      const matches=v.store.cards.filter(c=>safe(c.path)&&(label?(c.label||c.name)===label:c.path===pad.cardPath)&&(!section||c.section===section));
      if(matches.length!==1)return reply({error:"未找到唯一卡片",sections:matches.map(c=>c.section)},true);
      const card=matches[0],live=[pad,v.session?.previous?.draft].find(p=>p?.cardPath===card.path);
      const limit=Math.min(width??1600,host.settings.maxImageWidth);
      let canvas:HTMLCanvasElement,count:number,source:string,updatedAt:unknown;
      if(live){
        if(busy(live)||!live._loaded)return reply("等待停笔后重试",true);
        canvas=live.canvas;count=live.strokes.length;source=live.readOnly?"review-preview":"review-live";
      }else{
        const adapter=host.app.vault.adapter,dir=v.inkAttemptFolder(card),root=v.store.root+"/ink/";
        if(!safe(dir)||!dir.startsWith(root+"attempts/"))throw Error("无效的历史目录");
        const files=(await adapter.exists(dir)?(await adapter.list(dir)).files:[]).filter(f=>f.startsWith(dir+"/")&&/^\d{13}-[a-z0-9-]+\.json$/.test(f.slice(dir.length+1)));
        const file=files.sort().at(-1)??v.inkJsonPathFor(card);
        if(!safe(file)||!file.startsWith(root)||!file.endsWith(".json"))throw Error("无效笔迹路径");
        const stat=await adapter.stat(file);
        if(!stat||stat.size>8*1024*1024)return reply("没有可读的重做笔迹或文件过大",true);
        const data=JSON.parse(await adapter.read(file));
        if(data.cardPath!==card.path||!Array.isArray(data.strokes))throw Error("笔迹归属不匹配");
        const w=limit,h=Math.min(2200,Math.max(1,Math.round(w*pad._cssH/pad._cssW)));
        canvas=document.createElement("canvas");canvas.width=w;canvas.height=h;
        const box={x:0,y:0,w,h};
        // Reuse the plugin's own pen/eraser renderer with isolated caches and no input or save hooks.
        const copy=Object.assign(Object.create(Object.getPrototypeOf(pad)),{view:v,ctx:canvas.getContext("2d"),_cssW:w,_cssH:h,
          _pageBox:box,_legacyBox:box,_inkPaths:new WeakMap(),_brushStrokes:new WeakMap()});
        copy.strokes=data.strokes.map((s:unknown)=>copy._cleanStroke(s)).filter(Boolean);
        if(copy.strokes.length!==data.strokes.length)throw Error("无效笔迹");
        copy._redraw();count=copy.strokes.length;updatedAt=data.updatedAt;source="review-history";
      }
      if(!count)return reply({error:"本次重做尚无笔迹",source,card:card.path},true);
      const image=jpeg(canvas,limit);
      const info={reviewLabel:card.section+" · "+(card.label||card.name),strokeCount:count,source,updatedAt};
      const question=card.body?.split("## 题面")[1]?.split(/\n## |—— 题面来源/)[0]?.trim().slice(0,2500);
      return {content:[image,{type:"text" as const,text:JSON.stringify({...info,question})}],structuredContent:info,
        _meta:{pageImage:image,pageInfo:info}};
    }catch{return reply("重做笔迹读取失败，未切换页面或修改作答",true)}
  });
}
