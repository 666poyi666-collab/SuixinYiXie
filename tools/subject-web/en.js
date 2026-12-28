import {read,notify,openPdf,dark,pages} from './host.js'
import {enabled,records} from './portal.js'
import {YGUI,YGMemory} from './yigou-words/main.js'

function reading() {
  try {
    const pack=read('reading',null)
    if (!pack) return null
    const state=read('readingState',{edition:pack.edition,day:pack.start,days:{}})
    if (!pack.edition || !pack.papers || !Array.isArray(pack.days) || !pack.days[pack.start-1] ||
        !pack.days.every((ids,i)=>Array.isArray(ids) && typeof pack.docs[i]==='string' &&
          ids.every(id=>Array.isArray(pack.all[id]) && [0,1,2].includes(pack.lv[id]))) ||
        state.edition!==pack.edition || !pack.days[state.day-1] || !state.days ||
        !Object.values(state.days).every(d=>d.scores && d.levels && d.answers)) throw Error()
    for(const row of read('pending',[])){
      const [kind,edition,day,...tail]=row.key.split('/')
      if(!['paper','reading'].includes(kind)||edition!==String(pack.edition)||!pack.days[Number(day)-1])continue
      const log=state.days[day]||=( {scores:{},levels:{},answers:{}} )
      const id=tail.join('/'), [action,n]=row.action.split(':')
      if(kind==='paper')log.answers[id]=row.value
      else if(action==='rate')log.scores[id]=Number(n)
      else if(action==='level')log.levels[id]=Number(n)
    }
    return {pack,state,openPaper(name,page){
      if (!/^[^/\\#]+\.pdf$/i.test(name)) throw Error()
      openPdf({path:'英语/背单词/阅读练习/'+name,p:page})
    }}
  } catch { notify('阅读词包与进度不匹配，仍可浏览词族。'); return null }
}
pages({忆构词族(el){
  const library=read('library'), state=read('progress')
  if (!library.cards?.length || !library.words || !state?.progress) throw Error()
  state.logs ||= []
  const weekly=read('weekly',null)
  for(const row of read('pending',[])){
    if(!row.action.startsWith('rate:'))continue
    const [kind,day,idx]=row.key.split('/')
    const score=Number(row.action.slice(-1))
    if(kind==='word'&&row.progress)state.progress[row.key.slice(5)]=row.progress
    if(kind==='weekly'){
      const item=weekly?.lessons.find(l=>l.no===Number(day))?.items[Number(idx)]
      if(!item)continue
      const k=YGMemory.key(item)
      YGMemory.apply(state,item,score,{day:row.day.replaceAll('-',''),now:row.at,mode:item.type?'phrases':'words'})
      state.lessonMarks={...state.lessonMarks,[day]:{...state.lessonMarks?.[day],[k]:score}}
    }
  }
  // A desktop session may carry drafts, handwriting, or a scoring summary.
  state.sessions = {}
  let plan
  try { plan=read('plan',null) } catch { notify('学习计划不可用，仍可浏览词族。') }
  const ui=new YGUI.App({root:el,library,state,plan,theme:dark?'dark':'light',
    host:{reading:reading(),disableAutoSpeak:true}})
  ui.init()
},...(enabled?{阅读答题:records('阅读答题',[['题组','paper'],['词汇','reading'],['已记录','@logged']],'paper'),复习记录:records('英语复习',[['到期','@due'],['专项预习','weekly'],['单词','word'],['词族','family'],['阅读词汇','reading'],['已记录','@logged']],'@due')}:{} )})
