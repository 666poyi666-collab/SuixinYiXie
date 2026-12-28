// The host transfers one port to the top-level app origin. No filesystem or URL commands.
import {notify,openPdf,overlay} from './host.js'
let port, sequence=0
const pending=new Map()
export const enabled=!!document.getElementById('sx-host')
const ready=new Promise(resolve=>{
  window.addEventListener('message',event=>{
    if(port||event.data!=='sxxy:1'||!event.ports?.length||window!==window.top)return
    port=event.ports[0]
    port.onmessage=({data})=>{
      const row=JSON.parse(data)
      if(row.event){
        if(row.event==='resume' && row.context)window.dispatchEvent(new CustomEvent('sx-open',{detail:row.context}))
        if(row.event==='stale')notify('本学科有新进度，请重新打开后核对。')
        window.dispatchEvent(new CustomEvent('sx-refresh',{detail:row.event}))
        return
      }
      const item=pending.get(row.id)
      if(!item)return
      clearTimeout(item.timer);pending.delete(row.id)
      if(row.error)item.reject(Error(row.error));else item.resolve(row.data)
    }
    resolve()
  })
})
async function call(op,data={}){
  if(!enabled)throw Error('请在随心一写内打开此插件')
  if(!port)await new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>reject(Error('插件仍在连接，请稍后再试')),12000)
    ready.then(()=>{clearTimeout(timer);resolve()})
  })
  if(pending.size>=12)throw Error('正在处理，请稍候')
  const id=++sequence
  const raw=JSON.stringify({...data,id,op})
  if(raw.length>4*1024*1024)throw Error('本页笔迹过大，请保留当前页面')
  return new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>{pending.delete(id);reject(Error('尚未确认，请保留当前页面并检查同步'))},45000)
    pending.set(id,{timer,resolve,reject})
    port.postMessage(raw)
  })
}
export const entries=(type,query='',offset=0)=>call('list',{type,query,offset})
export const openItem=key=>call('open',{key})
const sending=new Set()
export async function commit(card,action,text=''){
  if(!card||sending.has(card.handle))throw Error('正在提交，请稍候')
  sending.add(card.handle)
  try{
    const result=await call('submit',{handle:card.handle,action,text})
    notify(result.message)
    window.dispatchEvent(new CustomEvent('sx-saved',{detail:{key:card.key,result}}))
    return result
  }finally{sending.delete(card.handle)}
}
const contexts=new Map()
export async function mark(key,action,text=''){
  if(contexts.has(key))throw Error('正在保存')
  contexts.set(key,true)
  try{return await commit(await openItem(key),action,text)}
  finally{contexts.delete(key)}
}
export function element(tag,css,text){
  const node=document.createElement(tag);node.className=css
  if(text)node.textContent=text
  return node
}
export function button(text,run,css='sp-btn'){
  const b=element('button',css,text);b.type='button'
  b.onclick=async e=>{
    if(!e.isTrusted||b.disabled)return
    b.disabled=true
    try{await run(b)}catch(error){notify(error.message||'未能完成，请检查本机资料')}
    finally{b.disabled=false}
  }
  return b
}
function noteBox(parent,card,a,done){
  parent.querySelector('.sp-input')?.remove()
  const box=element('div','sp-input'),edit=element('textarea','sp-entry')
  edit.placeholder=a.hint||a.label;edit.maxLength=8000;edit.setAttribute('aria-label',a.label)
  box.append(edit,button(a.label,async()=>{
    if(!edit.value.trim())throw Error('请填写内容')
    await done(a,edit.value)
  },'sp-btn sp-main'),button('取消',()=>box.remove()))
  parent.append(box);edit.focus()
}
async function picture(parent,card,answer){
  const {base64}=await call('photo',{handle:card.handle,answer})
  const img=element('img','sp-picture')
  img.alt=answer?'原图':'遮挡图';img.src='data:image/png;base64,'+base64;parent.append(img)
}
export function sheet(body,card,inline=false){
  const panel=element('section','sp-sketch'),bar=element('div','sp-actions'),canvas=element('canvas','sp-paper')
  canvas.width=1600;canvas.height=1200
  const ctx=canvas.getContext('2d',{alpha:false})
  let strokes=card.draft||[],active=null,chain=Promise.resolve(),failure=null,preview=false
  const init=()=>{ctx.fillStyle='#fff';ctx.fillRect(0,0,1600,1200);ctx.lineCap='round';ctx.lineJoin='round'}
  function ink(s,n){
    const p=s.p[n],q=s.p[n-1]||p
    ctx.strokeStyle=s.c||'#2847aa';ctx.lineWidth=(s.w||2)*1.6*(.5+(p[2]||.5))
    ctx.beginPath();ctx.moveTo(q[0]*1600,q[1]*1200);ctx.lineTo(p[0]*1600+.01,p[1]*1200);ctx.stroke()
  }
  function draw(rows){init();for(const s of rows)for(let n=0;n<s.p.length;n++)ink(s,n)}
  const label=element('small','sp-muted','仅本机草稿')
  let dirty=false,saving=false
  const save=()=>{
    dirty=true
    if(saving)return
    saving=true
    label.textContent='正在保存'
    chain=(async()=>{
      while(dirty){
        dirty=false
        try{
          await call('draft',{handle:card.handle,ink:strokes.slice()})
          failure=null
        }catch(e){failure=e;notify(e.message)}
      }
      saving=false
      label.textContent=failure?'草稿未保存':'草稿已保存'
    })()
  }
  const point=e=>{
    const r=canvas.getBoundingClientRect(),unit=x=>Math.max(0,Math.min(1,x))
    const p=active.p;p.push([unit((e.clientX-r.left)/r.width),unit((e.clientY-r.top)/r.height),e.pressure||.5,Math.round(e.timeStamp-active.start)])
    ink(active,p.length-1)
  }
  // Keep vertical pen strokes out of browser panning. Finger scroll is
  // handled separately so the review sheet never traps tablet navigation.
  let finger
  canvas.onpointerdown=e=>{
    if(e.pointerType==='touch'){
      if(!active&&!finger){
        const scroller=canvas.closest('.ybt-main,.sp-content,.sw-modal')
        if(scroller){canvas.setPointerCapture(e.pointerId);finger={id:e.pointerId,y:e.clientY,top:scroller.scrollTop,scroller}}
      }
      return
    }
    if(preview||active||e.button!==0)return
    finger=null
    canvas.setPointerCapture(e.pointerId)
    active={t:'pen',id:'web-'+Date.now()+'-'+e.pointerId+'-'+strokes.length,w:2,c:'#2847aa',p:[],pointer:e.pointerId,start:e.timeStamp}
    point(e)
  }
  canvas.onpointermove=e=>{
    if(finger?.id===e.pointerId){finger.scroller.scrollTop=finger.top+finger.y-e.clientY;return}
    if(active?.pointer!==e.pointerId)return
    const batch=e.getCoalescedEvents?.()
    for(const x of batch?.length?batch:[e])point(x)
  }
  canvas.onpointerup=e=>{
    if(finger?.id===e.pointerId){finger=null;return}
    if(active?.pointer!==e.pointerId)return
    point(e);delete active.pointer;delete active.start;strokes.push(active);active=null;save()
  }
  canvas.onpointercancel=e=>{
    if(finger?.id===e.pointerId)finger=null
    if(active?.pointer===e.pointerId){active=null;draw(strokes)}
  }
  draw(strokes)
  bar.append(element('b','','手写重做'),button('撤销',()=>{if(strokes.length&&!active&&!preview){strokes.pop();draw(strokes);save()}}),
    button('上次提交',async b=>{
      if(active)return
      if(preview){draw(strokes);preview=false;b.textContent='上次提交';return}
      const {ink}=await call('previous',{handle:card.handle})
      if(!ink.length)throw Error('还没有上次提交的笔迹')
      preview=true;draw(ink);b.textContent='返回草稿'
    }),label)
  if(inline)body.append(bar,canvas)
  else{panel.append(bar,canvas);body.append(panel)}
  return async()=>{if(active||preview)throw Error('请先回到草稿并抬笔');await chain;if(failure)throw failure}
}
export async function attach(body,key,options={}){
  const card=await openItem(key)
  const box=element('section','sp-detail')
  body.replaceChildren(box)
  if(!options.compact){
    box.append(element('small','sp-muted',card.kind+(card.status?'   ·   '+card.status:'')),element('h2','',card.title))
    if(card.prompt&&card.title!==card.prompt)box.append(element('p','sp-copy',card.prompt))
  }
  if(card.hint)box.append(element('small','sp-muted',card.hint))
  if(card.book)box.append(button('打开原书',()=>openPdf({path:card.book,p:card.page||1})))
  if(card.picture)await picture(box,card,false)
  const flush=card.hand?sheet(box,card):async()=>{}
  const more=element('div','sp-actions'),grades=element('div','sp-actions')
  const finish=async(action,text)=>{
    await flush()
    const result=await commit(card,action.id,text)
    const ok=element('section','sp-done')
    ok.append(element('b','','已保存 · '+action.label),element('p','',result.status||'等待电脑接收'))
    if(options.next)ok.append(button('下一项',options.next,'sp-btn sp-main'))
    ok.append(button('查看记录',()=>attach(body,key,options)))
    body.replaceChildren(ok)
  }
  for(const action of card.actions){
    const b=button(action.label,()=>action.text?noteBox(box,card,action,finish):finish(action,''),action.rating?'sp-btn sp-rate':'sp-btn')
    ;(action.rating?grades:more).append(b)
  }
  if(more.childElementCount)box.append(more)
  if(card.answer||card.solution){
    const answer=button('核对答案',async()=>{
      if(card.solution)await picture(box,card,true)
      if(card.answer)box.append(element('p','sp-copy sp-answer',card.answer))
      answer.remove();box.append(grades)
    },'sp-btn sp-main')
    box.append(answer)
  }else box.append(grades)
}
export function openReview(key){
  const box=element('section','sp-editor')
  overlay(box);attach(box,key).catch(e=>{box.textContent=e.message})
}
export function records(title,filters,first=''){
  return async root=>{
    const shell=element('div','sp-shell'),side=element('aside','sp-list'),body=element('article','sp-content')
    const label=element('h2','',title),options=element('div','sp-actions')
    const search=element('input','sp-search');search.placeholder='查找'+title;search.type='search'
    const rows=element('div','sp-rows')
    side.append(label,search,options,rows);shell.append(side,body);root.replaceChildren(shell)
    let type=first,query='',epoch=0,timer,token=0,chosen='',list=[]
    async function pick(row){
      const current=++token;chosen=row.key
      for(const b of rows.children)b.classList.toggle('sp-active',b.dataset.key===chosen)
      const detail=element('div','sp-editor')
      const next=()=>{const r=list[list.findIndex(x=>x.key===row.key)+1];if(r)return pick(r);return render(true)}
      try{await attach(detail,row.key,{next})}catch(e){detail.textContent=e.message}
      if(current===token)body.replaceChildren(detail)
    }
    async function render(reset,append=false){
      const seq=++epoch
      const r=await call('list',{type:type.startsWith('@')?'':type,query,due:type==='@due',logged:type==='@logged',offset:append?list.length:0})
      if(seq!==epoch)return
      if(!append){list=[];rows.replaceChildren()}else rows.querySelector('.sp-more')?.remove()
      list.push(...r.items)
      for(const item of r.items){
        const b=button('',()=>pick(item),'sp-row')
        b.dataset.key=item.key;b.classList.toggle('sp-active',item.key===chosen)
        b.append(element('b','',item.name),element('small','sp-muted',item.status||item.info||item.kind))
        rows.append(b)
      }
      if(list.length<r.total)rows.append(button('加载更多',()=>render(false,true),'sp-btn sp-more'))
      if(!r.total)rows.append(element('p','sp-muted','没有匹配项'))
      if(reset){
        if(r.total)await pick(list[0])
        else{++token;body.replaceChildren(element('p','sp-muted','换个分类或关键词试试'))}
      }
    }
    for(const [title,k] of filters){
      const b=button(title,()=>{type=k;for(const n of options.children)n.classList.toggle('sp-active',n===b);return render(true)})
      b.classList.toggle('sp-active',type===k);options.append(b)
    }
    search.oninput=()=>{query=search.value;clearTimeout(timer);timer=setTimeout(()=>render(true).catch(e=>notify(e.message)),180)}
    const update=()=>{if(root.isConnected)render(false).catch(e=>notify(e.message))}
    window.addEventListener('sx-refresh',update);window.addEventListener('sx-saved',update)
    await render(true)
  }
}
