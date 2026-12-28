import {render} from 'preact'
import {read,app,openPdf,notify,floating} from './host.js'
import {readPick} from './src/chem/jump-model.ts'

export const router = {
  cancel(){},
  async jump(target, feedback) {
    const ok = openPdf(target)
    feedback(ok ? (floating?'': '请在阅读器确认打开') : '原书或页码不可用', !ok)
  }
}

// Native 0.7 maps may have only rows. Project a disposable view for the original
// Selector without changing the parsed snapshot or inventing progress, dates or PDF targets.
function asBook(subject) {
  const raw = read(subject)
  if (!Array.isArray(raw?.rows) || !raw.rows.length) throw Error()
  const title = subject==='bio' ? '生物' : '化学'
  const list = v => Array.isArray(v) ? v : []
  const label = v => typeof v==='string' || typeof v==='number' ? String(v) : ''
  const names = Object.create(null)
  for (const [stage, name] of Object.entries(raw.names || {})) names[stage] = label(name)
  const cards = (items,group) => list(items).filter(t=>t && typeof t==='object').map(t=>({
    ...t, g:label(t.g)||group, t:label(t.t)||label(t.key)||group,
    p:typeof t.p==='string' && /^\d{1,6}$/.test(t.p) ? Number(t.p) : t.p,
    units:list(t.units)
  }))
  const rows = raw.rows.map((r,i)=>{
    if (!r || typeof r!=='object') throw Error()
    const stage = label(r.stage)
    names[stage] ??= ''
    return {...r, stage, id:label(r.id)||'@row-'+i, no:label(r.no), course:label(r.course)||title,
      lesson:label(r.lesson), blocks:label(r.blocks), topic:label(r.topic)||label(r.lesson)||title,
      learn:cards(r.learn,'讲义'), do:cards(r.do,'题卡'),
      times:list(r.times).filter(Array.isArray), relations:list(r.relations).filter(g=>Array.isArray(g?.keys))}
  })
  return {names,rows}
}

// A course action opens an actual indexed PDF with its selector docked.
// The course document remains cached, including answers not yet submitted.
export function openRound(subject,options={}) {
  let book
  try{book=asBook(subject)}catch{return notify('未读到本机题卡索引。')}
  const rid=options.rid||(options.day?'bio-'+options.day+'-1':'')
  const row=rid?book.rows.find(r=>r.id===rid):book.rows[0]
  if(!row)return notify('本机还没有这一轮的题卡。')
  const phase=options.phase==='do'?'do':'learn'
  const target=[...row[phase],...row[phase==='do'?'learn':'do']].find(item=>item.path&&item.p>0)
  if(!target)return notify('本轮没有可以定位的 PDF。')
  openPdf(target,true)
}

export function selector(subject) {
  let saved, book, seq = 0
  return async (el, options, current) => {
    book ??= asBook(subject)
    const {Selector} = await import('./src/chem/jump.tsx')
    if (!current()) return
    const start = subject === 'bio' ? 'bio-3-1' : 'x0-3'
    const initial = saved || readPick(null,book,start)
    if (!saved) {
      const row = book.rows.find(r=>r.id===initial.id)
      initial.phase = row.do.length && (subject==='bio'||!row.learn.length) ? 'do' : 'learn'
    }
    let rid = options?.rid
    if (options?.day) rid = 'bio-' + options.day + '-1'
    if (rid && !book.rows.some(r=>r.id===rid)) {
      notify('本地没有对应轮次，请在题卡内查找。')
      rid = undefined
    }
    const state = {subject, rid, phase:options?.phase, visible:true, seq:++seq}
    render(<Selector {...{app,book,router,initial,state}} remember={p=>saved=p} />,el)
  }
}
