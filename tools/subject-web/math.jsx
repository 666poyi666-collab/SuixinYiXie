import {render} from 'preact'
import {pages,app,read} from './host.js'
import {router} from './selectors.jsx'

pages({
  async 数学题卡(el) {
    // The desktop page index enumerates numeric physical pages. Reject unusable
    // page numbers before constructing it, while keeping the mistake list available.
    const book=read('math')
    if (!Array.isArray(book.rows) || !book.rows.length || !book.files ||
        Object.values(book.items).some(q=>!Number.isInteger(q.p)||q.p<1||q.p>999999)) throw Error()
    const {MathSelector} = await import('./src/chem/math-panel.tsx')
    render(<MathSelector app={app} router={router} seq={1}/>,el)
  },
  async 错题本(el) {
    const {mount} = await import('./mistakes.js')
    mount(el)
  }
})
