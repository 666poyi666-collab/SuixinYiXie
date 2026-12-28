import {render} from 'preact'
import {read,dark,pages,openPdf} from './host.js'
import {enabled,records} from './portal.js'
import {selector,openRound} from './selectors.jsx'

const atlas=el=>el.classList.add('atlas',dark?'dark':'light')
pages({
  生物题卡: selector('bio'),
  ...(enabled?{生物复习:records('生物复习',[['到期','@due'],['遮挡','image'],['整卡','atlas'],['加练','branch'],['错题','redo'],['全部','']],'@due')}:{}),
  async 课程安排(el) {
    const {Today}=await import('./atlas/today.jsx')
    atlas(el)
    render(<Today x={{practice:(file,p)=>openPdf({path:'生物语文/'+file,p})}}/>,el)
  },
  async 教材书架(el) {
    const {Shelves,shelf}=await import('./atlas/library.jsx')
    atlas(el)
    const pdf=(key,p)=>openPdf({path:'生物语文/人教版教材/'+shelf[key].filename,p})
    render(<Shelves x={{libraryState:{},pdf}}/>,el)
  }
},{
  生物题卡:'生物语文/插件源码/src/chem/biology.local.json',
  课程安排:'生物语文/插件源码/atlas/plan.json',
  教材书架:'生物语文/插件源码/atlas/shelf.json'
})
window.addEventListener('yigou-bio-jump',e=>openRound('bio',{day:e.detail.day,phase:'do'}))
