import {render} from 'preact'
import {read,pages,dark} from './host.js'
import {App} from './src/app.tsx'
import {enabled,records} from './portal.js'
import {submitChineseRating} from './src/logic/chinese.ts'
import {Store} from './src/storage.ts'

pages({语文(el){
  const store = new Store()
  const library = read('library'), state = read('state')
  if (!library.chinese?.items?.length || !state.chinese) throw Error()
  let schedule
  try { schedule = read('schedule',null) } catch { schedule = null }
  store.init(library,state,schedule||[])
  const chinese=store.state.chinese
  const items=new Map(library.chinese.items.map(x=>[x.id,x]))
  for(const row of read('pending',[])){
    const [kind,id,part]=row.key.split('/')
    if(kind==='zh'&&row.action.startsWith('rate:')&&chinese.schedules[id]&&items.has(id))
      submitChineseRating(store.state,items.get(id),Number(row.action.slice(-1)),new Date(row.at),0)
    if(kind==='segment'&&part)(chinese.segments??=[]).push({at:row.at,itemId:id,part,ok:row.action==='segment:ok'})
  }
  if (!schedule) store.rulesError='未读取语文安排，仅显示本地排期。'
  if (dark) store.state.settings.theme='dark'
  el.classList.add('wb-root-host')
  render(<App store={store} resume={{page:'zh-today'}}/>,el)
},...(enabled?{背诵记录:records('背诵与复习',[['篇目','zh'],['分段','segment'],['到期','@due'],['已记录','@logged']],'zh')}:{} )})
