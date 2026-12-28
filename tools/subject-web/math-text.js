import {notify} from './host.js'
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

// Plain DOM nodes only. Do not run a Markdown renderer that can follow links
// or embed the note's HTML, resources, scripts or Obsidian commands.
export function renderMarkdown(_app, source, body) {
  const text=String(source||'')
  body.replaceChildren()
  const blocks=text.trim().replace(/\$\$([\s\S]*?)\$\$|\\\[([\s\S]*?)\\\]/g,
    block=>block.replace(/\r?\n/g,' '))
  for (const line of blocks.split(/\r?\n/)) {
    const match=/^#{1,5} (.+)/.exec(line)
    const node=document.createElement(match?'strong':'span')
    const parts=(match?match[1]:line).split(/\*\*(.+?)\*\*/g)
    parts.forEach((part,i)=>{
      if(i%2){
        const bold=document.createElement('b')
        bold.textContent=part
        node.append(bold)
      }else node.append(part)
    })
    body.append(node,document.createTextNode('\n'))
  }
  if(text.length>24000||!/\$|\\[([]/.test(text))return
  return formulas().then(()=>{
    if(typeof window.renderMathInElement!=='function')return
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
