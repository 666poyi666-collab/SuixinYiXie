import {read,notify,overlay} from './host.js'
import {enabled,button,openReview} from './portal.js'
import {MistakeView} from './ybt-mistakes/main.js'

// Load the offline typesetter only when the mistake notebook needs it.
let loading
function formulas(){
  if(loading)return loading
  const file=path=>new Promise((resolve,reject)=>{
    const tag=document.createElement('script')
    tag.onload=resolve;tag.onerror=reject;tag.src=path
    document.head.append(tag)
  })
  const style=document.createElement('link')
  style.rel='stylesheet';style.href='formula/dist/katex.min.css'
  document.head.append(style)
  loading=file('formula/dist/katex.min.js')
    .then(()=>file('formula/dist/contrib/auto-render.min.js'))
    .catch(()=>notify('公式排版暂不可用，保留原文'))
  return loading
}
export function mount(el) {
  formulas()
  const rows=read('cards')
  const panel=new MistakeView(rows)
  const main=document.createElement('main')
  el.classList.add('ybt')
  main.className='ybt-main'
  el.append(main)
  if (read('cards-error',false)) notify('部分错题超出读取限制或不可用，当前仅显示已载入的题目。')
  panel.renderLibrary(main)
}

export function showCard(content,body,text,card) {
  content.classList.add('ybt')
  const question = card.sections['题面']
  if (!question) {
    body.textContent=text
  } else {
    const details=document.createElement('details'), label=document.createElement('summary')
    label.textContent='展开原卡全文与解析'
    details.append(label,document.createTextNode(text))
    body.append(document.createTextNode(question),details)
  }
  if(enabled&&card.path)content.append(button('手写重做与订正',()=>openReview('math/'+card.path),'sp-btn sp-main'))
  content.append(body)
  overlay(content)
  // Only typeset text nodes in the open card. Never feed Markdown into innerHTML.
  if(text.length<24000)formulas().then(()=>{
    if(!body.isConnected||typeof window.renderMathInElement!=='function')return
    try {
      window.renderMathInElement(body,{
        delimiters:[{left:'$$',right:'$$',display:true},{left:'\\[',right:'\\]',display:true},
          {left:'\\(',right:'\\)',display:false},{left:'$',right:'$',display:false}],
        throwOnError:false,trust:false,strict:'ignore',maxSize:8,maxExpand:320,
        errorCallback:()=>{}
      })
    } catch { /* Unsupported input stays readable as plain text. */ }
  })
}
