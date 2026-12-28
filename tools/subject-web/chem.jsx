import {render} from 'preact'
import {useState} from 'preact/hooks'
import {app,dark,pages} from './host.js'
import {enabled,records} from './portal.js'
import {selector} from './selectors.jsx'

function Desk({Chemistry}) {
  const [theme, set] = useState(dark ? 'dark' : 'light')
  return <Chemistry active store={{app}} theme={theme}
    cycleTheme={()=>set(theme==='dark'?'light':'dark')}/>
}
const select = pages({
  async 化学学习台(el) {
    const {Chemistry} = await import('./src/chem/view.tsx')
    el.classList.add('wb-root-host')
    render(<Desk Chemistry={Chemistry}/>,el)
  },
  化学题卡: selector('chem'),
  ...(enabled?{练习记录:records('化学练习',[['轮次','chem'],['习题','problem'],['题卡','chem-pdf'],['已记录','@logged']],'chem')}:{} )
},{
  化学学习台:'生物语文/插件源码/src/chem/course.local.json',
  化学题卡:'生物语文/插件源码/src/chem/jumps.local.json'
})
window.addEventListener('yigou-chem-jump',e=>select('化学题卡',e.detail))
