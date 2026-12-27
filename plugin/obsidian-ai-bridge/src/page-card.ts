export const PAGE_URI = "ui://obsidian/page-v4.html";
export const PAGE_MIME = "text/html;profile=mcp-app";

export const PAGE_HTML = String.raw`<!doctype html>
<html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<style>
:root{color-scheme:light dark;font:14px system-ui}body{margin:0}header,footer{display:flex;align-items:center;gap:10px;padding:10px;flex-wrap:wrap}
strong,span{flex:1}button{color:inherit;background:transparent;border:1px solid #8888;border-radius:10px;padding:7px 12px;cursor:pointer}
main{max-height:500px;overflow:auto;background:#8881}img{display:block;width:100%;margin:auto}img.full{width:auto;max-width:none}
footer{font-size:13px;line-height:1.5}button:disabled{opacity:.6}
</style>
<header><strong id="label">手写页面</strong><button id="zoom" disabled>原始大小</button></header>
<main><img id="sheet" alt="含手写笔迹的页面" hidden></main>
<footer><span id="status" role="status">正在读取页面…</span><button id="copy" disabled>复制原图</button><button id="direct" hidden>发送本页并只读核验</button><button id="attach" hidden>附加图片引用</button></footer>
<script>
const el=id=>document.getElementById(id), sheet=el("sheet"), statusLine=el("status"), attach=el("attach");
let caps, current, sent, directId, sequence=1;
function send(message){window.parent.postMessage({jsonrpc:"2.0",...message},"*")}
function share(){
  if(!current||sent||!caps?.updateModelContext?.image)return;
  sent=++sequence;
  send({id:sent,method:"ui/update-model-context",params:{content:[
    {type:"text",text:el("label").textContent},
    {type:"image",mimeType:current.mimeType,data:current.data}
  ]}});
}
function show(result){
  const state=result?._meta?.pageInfo||result?.structuredContent;
  if(result?.isError||state?.code){
    sheet.hidden=true; sheet.removeAttribute("src"); current=null; sent=0;
    el("label").textContent="未取得本页笔迹";
    el("copy").disabled=el("zoom").disabled=el("direct").disabled=attach.disabled=true;
    statusLine.textContent=state?.message||"页面读取失败，请核对文件和页码。";return
  }
  const image=result?._meta?.pageImage||result?.content?.find(c=>c.type==="image");
  if(!image?.data||!["image/jpeg","image/png"].includes(image.mimeType)){
    if (state?.page && !current) statusLine.textContent="客户端未提供卡片原图，请用 render_page_image 读取。";
    return;
  }
  const info=result._meta?.pageInfo||result.structuredContent||{};
  if(info.reviewLabel) el("label").textContent="重做 · "+info.reviewLabel+" · "+info.strokeCount+" 笔";
  else if(Number.isInteger(info.page)) {
    el("label").textContent="第 "+info.page+(Number.isInteger(info.pageCount)?" / "+info.pageCount:"")+" 页"+
      (info.inkLoadStatus==="no_sidecar"?" · 未收到笔迹文件":Number.isInteger(info.strokeCount)?" · "+info.strokeCount+" 笔":"")+
      (info.inkSource==="live"?" · 保存前快照":info.inkSource==="pending"?" · 保存中":"")+
      (info.inkRegion?" · 区域 "+info.inkRegion.strokeCount+" 笔（含 "+info.inkRegion.dotCount+" 个单点）":"");
  }
  if(current?.data===image.data)return;
  current=image; sent=0; attach.disabled=false; el("direct").disabled=false;
  sheet.hidden=true; el("zoom").disabled=el("copy").disabled=true;
  sheet.onerror=()=>{statusLine.textContent="图片解码失败。"};
  sheet.onload=()=>{sheet.hidden=false;el("zoom").disabled=false;el("copy").disabled=false;statusLine.textContent="已显示页面。";share()};
  sheet.src="data:"+image.mimeType+";base64,"+image.data;
  attach.hidden=!(window.openai?.uploadFile&&window.openai?.setWidgetState);
}
el("zoom").onclick=()=>{el("zoom").textContent=sheet.classList.toggle("full")?"适应宽度":"原始大小"};
el("copy").onclick=async()=>{
  try {
    const canvas=document.createElement("canvas");
    canvas.width=sheet.naturalWidth;canvas.height=sheet.naturalHeight;
    canvas.getContext("2d").drawImage(sheet,0,0);
    const png=new Promise((resolve,reject)=>canvas.toBlob(blob=>blob?resolve(blob):reject(),"image/png"));
    await navigator.clipboard.write([new ClipboardItem({"image/png":png})]);
    statusLine.textContent="已复制图片。请粘贴到输入框，看到缩略图后再发送。";
  } catch {
    statusLine.textContent="浏览器未允许复制，请右键或长按图片，选择复制图像。";
  }
};
el("direct").onclick=()=>{
  if(!current||!caps?.message?.image)return;
  directId=++sequence;
  el("direct").disabled=true;
  statusLine.textContent="正在发送本页图片…";
  send({id:directId,method:"ui/message",params:{role:"user",content:[
    {type:"text",text:"请只读核验"+el("label").textContent+"的手写过程。先描述可见的具体手写细节，无法查看时请说明。不要修改笔记、批注或学习记录。"},
    {type:"image",mimeType:current.mimeType,data:current.data}
  ]}});
};
attach.onclick=async()=>{
  const image=current;
  attach.disabled=true;
  try{
    const bytes=Uint8Array.from(atob(image.data),ch=>ch.charCodeAt(0));
    const file=new File([bytes],image.mimeType==="image/png"?"page.png":"page.jpg",{type:image.mimeType});
    const {fileId}=await window.openai.uploadFile(file);
    if(!fileId||current!==image)throw Error();
    await window.openai.setWidgetState({modelContent:el("label").textContent,imageIds:[fileId]});
    statusLine.textContent="已提交图片引用。若模型仍看不到，请复制原图后粘贴。";
  }catch{statusLine.textContent="当前客户端未能附图。";attach.disabled=false}
};
window.addEventListener("message",e=>{
  if(e.source!==parent||e.data?.jsonrpc!=="2.0")return;
  const m=e.data;
  if(m.id===1&&m.result){caps=m.result.hostCapabilities;el("direct").hidden=!caps?.message?.image;send({method:"ui/notifications/initialized",params:{}});share()}
  if(m.method==="ui/notifications/tool-result")show(m.params);
  if(directId&&m.id===directId){
    const failed=m.error||m.result?.isError;
    statusLine.textContent=failed?"发送失败，请复制原图后粘贴。":"客户端已接受发送请求，请核对回复中的手写细节。";
    el("direct").disabled=!failed;
  }
  if(sent&&m.id===sent&&!directId)statusLine.textContent=m.error?"已显示，客户端未接收图片上下文。":"已提交图片上下文，模型能否读图需看回复。";
});
function legacy(){show({structuredContent:window.openai?.toolOutput,_meta:window.openai?.toolResponseMetadata})}
window.addEventListener("openai:set_globals",legacy);
send({id:1,method:"ui/initialize",params:{protocolVersion:"2026-01-26",appInfo:{name:"Obsidian page",version:"1.0.0"},appCapabilities:{}}});
legacy();
</script></html>`;
