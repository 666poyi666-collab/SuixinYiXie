import {render} from 'preact'
import {read,pages,dark} from './host.js'
import {App} from './src/app.tsx'
import {Store} from './src/storage.ts'

pages({语文(el){
  const store = new Store()
  const library = read('library'), state = read('state')
  if (!library.chinese?.items?.length || !state.chinese) throw Error()
  let schedule
  try { schedule = read('schedule',null) } catch { schedule = null }
  store.init(library,state,schedule||[])
  if (!schedule) store.rulesError='未读取语文安排，仅显示本地排期。'
  if (dark) store.state.settings.theme='dark'
  el.classList.add('wb-root-host')
  render(<App store={store} resume={{page:'zh-today'}}/>,el)
}})
