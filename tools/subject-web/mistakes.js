import {read,notify,overlay} from './host.js'
import {enabled,commit,mark,openItem,sheet,entries} from './portal.js'
import {MistakeView,CardStore,MarksStore,NotesView,NotesStore,parseNote,S,parseCard,parseMark,h,button} from './ybt-mistakes/main.js'
import {renderMarkdown} from './math-text.js'

function files(name) {
  return read(name,[]).map(([path,text])=>({path,text,basename:path.split('/').pop().slice(0,-3)}))
}

function reviews(key='reviews'){
  const rows=[]
  try{
    for(const line of read(key,'').split(/\r?\n/)){
      if(!line.trim())continue
      const row=JSON.parse(line)
      if(typeof row?.date==='string')rows.push(row)
    }
  }catch{notify('部分复习记录无法读取，请核对电脑端记录。')}
  return rows
}

function modal(title){
  const el=h('section','ybt-modal')
  el.append(h('h2',null,title))
  overlay(el)
  return el
}

function viewText(title,text){
  const box=modal(title),body=h('div','ybt-modal-body markdown-rendered')
  box.append(body)
  renderMarkdown(null,text,body)
}

// The original views own layout and scheduling. Android validates identity,
// action, base version and draft on every submission before we update the view.
class TabletReview extends MistakeView {
  constructor(el) {
    super()
    this.store=new CardStore()
    this.store.root='数学/错题'
    this.store.cards=files('cards').map(file=>parseCard(file.text,file))
    this.store.byPath=new Map(this.store.cards.map(c=>[c.path,c]))
    this.store.log=reviews()
    this.marksStore=new MarksStore()
    this.marksStore.root=this.store.root+'/marks'
    this.marksStore.marks=files('marks').map(file=>parseMark(file.text,file))
    this.inbox=files('inbox')
    for(const row of read('pending',[])){
      const key=row.key.slice(5)
      if(row.key.startsWith('mark/')&&row.action==='mark-done'){
        const m=this.marksStore.marks.find(m=>m.path===key)
        if(m)m.status='done'
      }else if(row.key.startsWith('math/')){
        const card=this.store.byPath.get(key)
        if(!card)continue
        if(row.action==='correct')card.wrongStatus='corrected'
        if(/^rate:[1-4]$/.test(row.action))this.applyScore(card,Number(row.action.slice(-1)),row.day)
      }
    }
    el.classList.add('ybt-host')
    this.root=h('div','ybt')
    this.root.tabIndex=0
    el.append(this.root)
    if(read('cards-error',false))notify('部分错题资料无法读取，请核对同步。')
    this.root.addEventListener('keydown',event=>{
      if(this.tab!=='study'||!this.session||event.target.matches('input,textarea,button')||event.repeat)return
      if(event.key===' '){event.preventDefault();this.setAnswerOpen(!this.session.answerOpen)}
      if(event.key==='Escape')this.setAnswerOpen(false)
    })
  }
  async render(){
    clearInterval(this.timerId)
    if(this.tab==='study'&&this.session)this.timerId=setInterval(()=>this.updateTimer(),1000)
    await super.render()
  }
  renderTop(){
    super.renderTop()
    if(!enabled||this.session&&this.session.idx<this.session.paths.length)return
    const refresh=button('↻','ybt-icon-btn',event=>{
      if(event.isTrusted)location.href='sxxy-subject://refresh/'
    })
    refresh.setAttribute('aria-label','重新读取卡片')
    this.root.querySelector('.ybt-top-right').append(refresh)
  }
  renderToday(main){
    super.renderToday(main)
    if(enabled)main.querySelector('.ybt-hero-actions').append(button('新建错题','ybt-ghost',()=>this.newMistake()))
  }
  async newMistake(){
    const box=modal('新建错题')
    const source=h('select','ybt-select'),entry=h('textarea','ybt-note')
    source.setAttribute('aria-label','来源讲义')
    entry.setAttribute('aria-label','题号、原答或错因')
    entry.placeholder='题号、原答或错因'
    entry.rows=5
    entry.maxLength=8000
    source.add(new Option('选择来源讲义',''))
    box.append(source,entry,h('p','ybt-modal-desc','发送至电脑学习收件，确认后再导入。'))
    const send=button('提交错题','ybt-primary',async()=>{
      if(!source.value||!entry.value.trim())return notify('请选择讲义并填写错题内容')
      send.disabled=true
      try{
        await mark(source.value,'mistake',entry.value)
        box.closest('.sw-shade')?.remove()
      }catch(e){notify(e.message)}finally{send.disabled=false}
    })
    box.append(send)
    try{
      let at=0
      do{
        const result=await entries('document','',at)
        for(const r of result.items)source.add(new Option(r.info||r.name,r.key))
        at+=result.items.length
        if(!result.items.length||at>=result.total)break
      }while(box.isConnected)
    }catch(e){notify(e.message)}
  }
  startSession(paths){
    if(!paths.length||this._grading)return
    const begin=()=>{
      this.session={paths,idx:0,startedAt:Date.now(),scores:[],answerOpen:false,reveal:false}
      this.tab='study'
      this.render()
    }
    if(!this.session||this.session.idx>=this.session.paths.length)return begin()
    const box=modal('上次复习还未完成')
    const close=()=>box.closest('.sw-shade')?.remove()
    box.append(button('继续上次','ybt-primary',()=>{close();this.tab='study';this.render()}),
      button('开始新一批','ybt-ghost',()=>{close();begin()}))
  }
  exitSession(){
    if(this._grading)return
    if(this.session?.idx>=this.session?.paths.length)this.session=null
    this.tab='today'
    this.render()
  }
  skipCurrent(){
    if(!this._grading&&this.session)this.advance()
  }
  advance(){
    this.session.idx++
    this.session.answerOpen=this.session.reveal=false
    this.render()
  }
  async padFor(card,main){
    this.pad=null
    if(!enabled)return
    try{
      const item=await openItem('math/'+card.path)
      if(main!==this.mainEl)return
      const el=h('div','ybt-tablet-pad')
      const flush=item.hand?sheet(el,item,true):async()=>{}
      const bar=el.querySelector('.sp-actions')
      const canRate=[1,2,3].every(n=>item.actions.some(a=>a.id==='rate:'+n))
      if(!canRate)el.prepend(h('p','ybt-mode-hint',item.hint||'此题当前仅可查看'))
      return this.pad={item,el,bar,flush,canRate}
    }catch(e){notify(e.message)}
  }
  applyScore(card,score,date){
    Object.assign(card,S.grade(card,score,date),{lastReviewed:date,reps:card.reps+1})
    if(score<3)card.wrongStatus='open'
    this.store.log.push({date,label:card.label||card.name,section:card.section,score,due:card.due})
  }
  gradeCurrent(score){
    if(this._grading||!this.session?.answerOpen||!this.pad?.canRate)return
    if(score===3)return this.saveScore(score,false)
    const box=modal('这道题订正了吗？')
    const finish=done=>{box.closest('.sw-shade')?.remove();this.saveScore(score,done)}
    const actions=h('div','ybt-modal-actions ybt-correction-actions')
    actions.append(button('未订正','ybt-ghost',()=>finish(false)),button('已订正','ybt-primary',()=>finish(true)))
    box.append(actions)
  }
  async saveScore(score,corrected){
    const pad=this.pad, session=this.session
    if(!session||this._grading||!pad?.canRate||!session.answerOpen)return
    const card=this.store.byPath.get(session.paths[session.idx])
    if(!card||pad.item.key!=='math/'+card.path)return
    this._grading=true
    this.root.classList.add('is-grading')
    try{
      await pad.flush()
      const result=await commit(pad.item,'rate:'+score)
      if(!result.duplicate)this.applyScore(card,score,S.fmt(new Date()))
      session.scores.push(score)
      if(corrected){
        try{await mark(pad.item.key,'correct');card.wrongStatus='corrected'}
        catch{notify('评分已保存，订正状态未保存，请重新核对。')}
      }
      this.advance()
    }catch(e){notify(e.message)}
    finally{this._grading=false;this.root.classList.remove('is-grading')}
  }
  async completeMark(item){
    if(this.marking)return
    this.marking=true
    try{await mark('mark/'+item.path,'mark-done');item.status='done';this.render()}
    catch(e){notify(e.message)}
    finally{this.marking=false}
  }
  openMarkTarget(item){
    const card=this.findCardForMark(item)
    if(card)this.openCardDetail(card)
    else this.openMarkPreview(item)
  }
  openMarkPreview(item){viewText(item.title,item.body)}
  openInboxPreview(file,text){viewText(file.basename,text.replace(/^---\r?\n[\s\S]*?\r?\n---\r?\n/,''))}
}

export function mount(el){
  if(!Array.isArray(read('cards')))throw Error()
  return new TabletReview(el).render()
}

class TabletNotes extends NotesView {
  async markNoteDone(note){
    if(this.saving||!enabled)return
    this.saving=true
    try{
      await mark('note/'+note.path,'studied')
      note.status='背过'
      this.render()
    }catch(e){notify(e.message)}finally{this.saving=false}
  }
}

export function mountNotes(el){
  const view=new TabletNotes(),store=new NotesStore()
  view.store=store
  store.notes=files('notes').map(file=>parseNote(file.text,file)).filter(n=>n.status!=='archived')
    .sort((a,b)=>a.section.localeCompare(b.section)||a.title.localeCompare(b.title))
  store.byPath=new Map(store.notes.map(n=>[n.path,n]))
  store.reviews=reviews('noteLog')
  for(const row of read('pending',[])){
    if(row.key.startsWith('memory/')&&row.action.startsWith('rate:')){
      const parts=row.key.slice(7).split('/'),card=Number(parts.pop())
      store.reviews.push({date:row.day,note:parts.join('/'),card})
    }else if(row.key.startsWith('note/')&&row.action==='studied'){
      const note=store.byPath.get(row.key.slice(5))
      if(note)note.status='背过'
    }
  }
  store.appendReview=async e=>{
    await mark('memory/'+e.note+'/'+e.card,'rate:'+e.score)
    store.reviews.push(e)
    const count=view.root.querySelector('.ybt-tab-badge')
    if(count)count.textContent=String(store.totalDue()||'')
  }
  el.classList.add('ybt-host')
  view.root=h('div','ybt mn-notes')
  view.root.tabIndex=0
  el.append(view.root)
  if(read('cards-error',false))notify('部分笔记无法读取，请核对同步。')
  return view.render()
}
