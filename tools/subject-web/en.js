import {read,notify,openPdf,dark,pages} from './host.js'
import {YGUI} from './yigou-words/main.js'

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
  // A desktop session may carry drafts, handwriting, or a scoring summary.
  state.sessions = {}
  let plan
  try { plan=read('plan',null) } catch { notify('学习计划不可用，仍可浏览词族。') }
  const ui=new YGUI.App({root:el,library,state,plan,theme:dark?'dark':'light',
    host:{reading:reading(),disableAutoSpeak:true}})
  ui.init()
}})
