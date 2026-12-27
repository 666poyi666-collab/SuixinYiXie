// A user-triggered round trip on the existing sync folder. Nothing is opened, imported or rendered.
// The reply describes the instant when Obsidian handled this particular check, never a live connection.
const HANDOFF=/^([a-f0-9]{24})\.check\.json$/;
const TTL=10*60*1000;
export async function replyToChecks(service,files,ready,now=Date.now()) {
  if(!service.live||!service.desktop)return;
  const known=service.handledTabletChecks??=new Map();
  let left=16;
  for(const file of files){
    const match=String(file).split("/").at(-1)?.match(HANDOFF);
    if(!match||file!==service.path(match[1],"check"))continue;
    if(--left<0)break;
    try {
      const stat=await service.adapter.stat(file);
      if(!stat||stat.size>512)continue;
      const previous=known.get(file);
      if(previous?.mtime===stat.mtime&&previous?.size===stat.size&&now-previous.checked<15000)continue;
      const check=await service.read(file);
      if(!check||check.schema!==1||typeof check.request!=="string"||!/^[a-f0-9]{32}$/.test(check.request)
              ||!Number.isSafeInteger(check.sentAt)||Math.abs(now-check.sentAt)>TTL)continue;
      const replyPath=service.path(match[1],"reply");
      const existing=previous?.request===check.request?previous:await service.read(replyPath);
      if(!service.live)return;
      if(existing?.request!==check.request||existing?.sentAt!==check.sentAt){
        await service.adapter.write(replyPath,JSON.stringify({schema:1,request:check.request,sentAt:check.sentAt,
          confirmedAt:now,state:ready?"ready":"received"}));
      }
      known.set(file,{mtime:stat.mtime,size:stat.size,checked:now,request:check.request,sentAt:check.sentAt});
      if(known.size>32)known.delete(known.keys().next().value);
    } catch { /* A partial file must not interrupt ink receipts. */ }
  }
}
