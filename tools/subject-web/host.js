// One document per subject. Typed messages go through portal.js, with no direct file or network access.
export const root = document.getElementById('root')
const tabs = document.getElementById('modes')
const notice = document.getElementById('notice')
const snapshot = new Map()
for (const node of document.querySelectorAll('script[type="application/json"][id^="sw-"]')) {
  snapshot.set(node.id.slice(3), node.textContent)
  node.remove()
}
const parsed = new Map()
export function read(key, fallback) {
  if (parsed.has(key)) return parsed.get(key)
  if (!snapshot.has(key)) {
    if (!snapshot.has(key+'-error') && arguments.length > 1) return fallback
    throw new Error('资料未同步或读取失败')
  }
  const value = JSON.parse(snapshot.get(key))
  snapshot.delete(key)
  parsed.set(key, value)
  return value
}
export const books = read('books', [])
export const dark = read('dark', false)
document.body.classList.toggle('theme-dark', dark)
const transient = new Map()
export const memory = {getItem:key=>transient.get(key)??null, setItem:(key,value)=>transient.set(key,value)}
// The original widgets use the workspace name solely to scope transient preferences.
export const app = {vault:{getName:()=> '随心一写'},workspace:{}}
if (!Array.prototype.at) Object.defineProperty(Array.prototype,'at',{
  value(i) {return this[i<0 ? this.length+i : i]},configurable:true
})
if (!window.ResizeObserver) window.ResizeObserver = class {
  observe() {}
  disconnect() {}
}

let messageTimer
export function notify(text) {
  notice.textContent = text
  notice.hidden = false
  clearTimeout(messageTimer)
  messageTimer = setTimeout(()=>{ notice.hidden = true }, 4000)
}
export function openPdf(target) {
  const page = target?.p, index = books.indexOf(target?.path)
  if (index < 0 || !Number.isInteger(page) || page < 1 || page > 999999) {
    notify('未找到唯一的本机原书或有效物理页，请核对目录并重新扫描。')
    return false
  }
  let url = 'sxxy-subject://pdf/'+index+'/'+page
  const a = target.anchor
  if (Array.isArray(a) && a.length>=2 && [a[0],a[1]].every(n=>Number.isFinite(n)&&n>=0&&n<=1))
    url += '/'+Math.round(a[0]*1e6)+'/'+Math.round(a[1]*1e6)
  // WebView cancels this navigation. Android independently checks gesture, origin, book
  // and physical page, then presents the only confirmation capable of leaving this view.
  window.location.href = url
  return true
}
export function overlay(body) {
  const box = document.createElement('div'), close = document.createElement('button')
  const panel = document.createElement('section')
  box.className = 'sw-shade'
  panel.className = 'sw-modal'
  panel.setAttribute('role','dialog')
  panel.setAttribute('aria-modal','true')
  close.textContent = '关闭'
  close.className = 'sw-close'
  close.onclick = ()=>box.remove()
  box.onclick = e=>{ if(e.target === box) box.remove() }
  box.onkeydown = e=>{ if(e.key === 'Escape'){ e.stopPropagation();box.remove() } }
  panel.append(close,body)
  box.append(panel)
  document.body.append(box)
  close.focus()
}
export function showText(title, text) {
  const el = document.createElement('article'), heading = document.createElement('h2')
  heading.textContent = title
  el.append(heading,document.createTextNode(text))
  overlay(el)
}

function failed() {
  for (const overlay of document.querySelectorAll('body > .sw-shade')) overlay.remove()
  notice.hidden = true
  const el = document.createElement('p')
  el.className = 'sw-status'
  el.setAttribute('role','alert')
  el.textContent = '该页资料未同步、格式不兼容或加载失败。可切换其他页面，或回书库核对同步状态。'
  // Keep independent tabs accessible if one plugin encounters a malformed record.
  const active = root.querySelector('.sw-view:not([hidden])')
  ;(active || root).replaceChildren(el)
}
window.addEventListener('error', failed)
window.addEventListener('unhandledrejection', failed)

export function pages(entries, sources = {}) {
  // Keep each source tree mounted while switching tabs, including its search and scroll.
  const views = new Map()
  for (const [name, mount] of Object.entries(entries)) {
    const button = document.createElement('button')
    button.textContent = name
    button.onclick = ()=>select(name)
    tabs.append(button)
    views.set(name,{mount, button})
  }
  function select(name, options) {
    const view = views.get(name)
    for (const v of views.values()) {
      v.button.setAttribute('aria-pressed', String(v===view))
      if (v.el) v.el.hidden = v!==view
    }
    if (view.el && !options) return
    if (!view.el) {
      view.el = document.createElement('div')
      view.el.className = 'sw-view'
      root.append(view.el)
    }
    const token = view.token = {}
    Promise.resolve().then(async()=>{
      await view.mount(view.el, options, ()=>view.token===token)
      if (view.token === token && !view.el.firstElementChild) throw Error('空白页面')
    }).catch(()=>{
      if (view.token !== token) return
      view.el.textContent = ''
      const p = document.createElement('p')
      p.className='sw-status'
      p.setAttribute('role','alert')
      p.textContent=name+'资料不可用，请核对本机同步和插件版本。'+
        (sources[name] ? ' 相关文件 '+sources[name] : '')
      view.el.append(p)
    })
  }
  tabs.hidden = views.size < 2
  root.replaceChildren()
  select(views.keys().next().value)
  return select
}

// YGUI uses string templates. Parse them in an inert template and copy only the
// vocabulary used by its controls and inline SVG. In particular never attach
// user-provided links, resource URLs, events, embedded documents or custom elements.
const tags = new Set(('main header nav article aside section footer div p span strong b i em u s small mark ruby rt br hr '+
  'ul ol li dl dt dd h1 h2 h3 h4 h5 h6 sub sup time table thead tbody tr td th pre code '+
  'button input label select option optgroup textarea output progress details summary canvas '+
  'svg g path rect circle line polyline polygon ellipse title defs lineargradient stop').split(' '))
const attrs = new Set(('class role type value disabled readonly checked selected multiple hidden lang dir autocomplete '+
  'placeholder inputmode maxlength min max step spellcheck rows cols tabindex title for width height '+
  'viewbox xmlns d r cx cy x y x1 x2 y1 y2 rx ry points transform fill-rule clip-rule stroke-width '+
  'stroke-linecap stroke-linejoin stroke-dasharray stroke-dashoffset opacity fill-opacity offset stop-color').split(' '))
export function safeMarkup(parent, html) {
  const template = document.createElement('template')
  template.innerHTML = html
  for (const el of template.content.querySelectorAll('*')) {
    if (!tags.has(el.localName.toLowerCase())) { el.remove();continue }
    for (const attr of [...el.attributes]) {
      const name=attr.name.toLowerCase(), value=attr.value
      if (attrs.has(name) || /^(aria|data)-[a-z0-9-]+$/.test(name)) continue
      if (name==='id' && /^yg[-a-z0-9_]*$/i.test(value)) continue
      if ((name==='style'||name==='stroke'||name==='fill') &&
          !/url|expression|image-set|@|\\|\/\*|[<>]/i.test(value)) continue
      el.removeAttribute(attr.name)
    }
    if (el.hasAttribute('data-answer')&&!document.getElementById('sx-host')) el.readOnly=true
    if (el.hasAttribute('data-ref')) el.disabled = true
    if (!document.getElementById('sx-host')&&el.matches('[data-action="read-score"],[data-action="read-level"]'))el.remove()
    if (el.matches('[data-action="read-listen"],'+
       '[data-action="read-copy"],[data-action="read-hearOption"],[data-action="speak"],[data-view="settings"]')) el.remove()
  }
  parent.replaceChildren(template.content)
}
