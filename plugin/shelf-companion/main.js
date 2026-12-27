const {Plugin, Notice, Modal} = require('obsidian')
const {copyFile, stat, realpath, readFile} = require('node:fs/promises')
const {constants} = require('node:fs')
const {resolve, relative, isAbsolute, sep} = require('node:path')

const grammar = '01 语法填空（题目+答案，答案在最后）.pdf'
const clean = (file, choices) => choices.has(file.path) ? choices.get(file.path) : file.name === grammar
function viewerOf(view) {
  const candidates = [view.viewer?.child?.pdfViewer?.pdfViewer, view.viewer?.child?.pdfViewer,
    view.viewer?.pdfViewer, view.pdfViewer, view]
  return candidates.find(v => typeof v?.getPageView === 'function')
}
function dispose(state) {
  state.task?.cancel()
  state.cover.remove()
  state.el.classList.remove('sxxy-paper-active')
  state.cover.width = state.cover.height = 0
}
function renderView(view, records, keep, problem) {
  const viewer = viewerOf(view)
  if (!viewer) {problem(); return}
  const pages = view.containerEl.querySelectorAll('.pdfViewer .page[data-page-number]')
  for (const el of pages) {
    const rect = el.getBoundingClientRect()
    if (!rect.width || !rect.height || rect.bottom < -150 ||
      rect.top > el.ownerDocument.defaultView.innerHeight + 150) continue
    const page = viewer.getPageView(Number(el.dataset.pageNumber) - 1)
    const src = page?.canvas || el.querySelector('.canvasWrapper > canvas:not(.sxxy-clean-paper)')
    const pdf = page?.pdfPage, vp = page?.viewport
    if (!pdf || !src?.width || !src.height || !vp?.width || !vp.height || !el.contains(src)) continue
    if (page.renderingState != null && page.renderingState !== 3) continue
    const key = [view.file.path, src.width, src.height, vp.scale, vp.rotation].join('|')
    const old = records.get(el)
    keep.add(el)
    if (old && old.src === src && old.key === key && old.pdf === pdf &&
      (old.task || old.cover.isConnected)) continue
    if (old) dispose(old)
    const cover = el.ownerDocument.createElement('canvas')
    const ratio = Math.min(1, Math.sqrt(12582912 / (src.width * src.height)))
    cover.width = Math.max(1, Math.round(src.width * ratio))
    cover.height = Math.max(1, Math.round(src.height * ratio))
    cover.className = 'sxxy-clean-paper'
    cover.setAttribute('aria-hidden','true')
    const state = {src, pdf, el, cover, key}
    records.set(el, state)
    const fail = () => {
      if (records.get(el) !== state) return
      state.task = null
      dispose(state)
      records.delete(el)
      problem()
    }
    try {
      const transform = [cover.width/vp.width, 0, 0, cover.height/vp.height, 0, 0]
      // Render onto a separate canvas in the existing paper wrapper. Never edit PDF bytes,
      // the viewer's canvas, the handwriting layer, the text selection or the grading service.
      state.task = pdf.render({canvas:cover, canvasContext:cover.getContext('2d'),
        viewport:vp, transform, annotationMode:0, background:'white'})
      state.task.promise.then(() => {
        if (records.get(el) !== state)return
        if (!el.contains(src) || (page.canvas && page.canvas!==src)) {
          records.delete(el);dispose(state);return
        }
        state.task = null
        src.after(cover)
        el.classList.add('sxxy-paper-active')
      }).catch(fail)
    } catch { fail() }
  }
}

async function checkedPath(root, name) {
  const file = resolve(root,name)
  const rel = relative(root,file)
  if (!rel || rel === '..' || rel.startsWith('..'+sep) || isAbsolute(rel)) throw Error('目录不匹配')
  if (await realpath(file) !== file) throw Error('请先核对目录链接')
  return file
}
// Only invoked by the manual "补齐" command after a real vault rename notification.
async function pair(root, before, after) {
  const base = await realpath(root)
  const pdf = await checkedPath(base, after)
  const src = await checkedPath(base, before+'.ink.json')
  try {
    await stat(resolve(base,before))
    throw Error('旧讲义仍在原处，保留两边文件')
  } catch (err) { if (err.code !== 'ENOENT') throw err }
  const meta = await stat(src)
  if (!meta.isFile() || !meta.size || meta.size > 134217728) throw Error('请在电脑核对原笔迹')
  const bytes = await readFile(src)
  const data = JSON.parse(bytes.toString('utf8').replace(/^\uFEFF/,''))
  if (data.version !== 3 || !data.pages || typeof data.pages !== 'object' || Array.isArray(data.pages))
    throw Error('无法确认原笔迹格式')
  const now = await stat(src)
  if (now.mtimeMs !== meta.mtimeMs || now.size !== bytes.length) throw Error('原笔迹正在变化')
  const dst = pdf+'.ink.json'
  await copyFile(src,dst,constants.COPYFILE_EXCL)
  if (!(await readFile(dst)).equals(bytes) || !(await readFile(src)).equals(bytes))
    throw Error('文件有变化，请先核对两份副本')
}

function confirmPair(app,before,after){
  return new Promise(resolve=>{
    class Prompt extends Modal {
      onOpen(){
        this.titleEl.setText('补齐移动后的笔迹副本')
        this.contentEl.createEl('p',{text:'请先确认各端已停笔、同步传输完成。只复制原笔迹到新位置，保留旧文件。'})
        this.contentEl.createEl('p',{text:before+' → '+after})
        const actions=this.contentEl.createDiv({cls:'modal-button-container'})
        actions.createEl('button',{text:'取消'}).onclick=()=>this.close()
        actions.createEl('button',{text:'复制并校验',cls:'mod-cta'}).onclick=()=>{resolve(true);this.close()}
      }
      onClose(){resolve(false)}
    }
    new Prompt(app).open()
  })
}
class ShelfCompanion extends Plugin {
  async onload() {
    const saved = await this.loadData()
    this.choices = new Map((saved?.choices || []).filter(p=>Array.isArray(p)&&typeof p[0]==='string'&&typeof p[1]==='boolean'))
    this.records = new Map()
    this.moves = new Map()
    const active = () => {
      const f = this.app.workspace.getActiveFile()
      return f?.extension?.toLowerCase() === 'pdf' ? f : null
    }
    const toggle = () => {
      const f = active()
      if (!f) { new Notice('请先打开 PDF 讲义'); return }
      const hide = !clean(f,this.choices)
      this.choices.set(f.path,hide)
      this.persist()
      this.update()
      new Notice(hide?'已选隐藏原有批注，保留新手写':'已恢复 PDF 原有批注')
    }
    this.addCommand({id:'toggle-source',name:'当前讲义 · 显示或隐藏原有批注',
      checkCallback:check=>{if(!active())return false;if(!check)toggle();return true}})
    this.addRibbonIcon('layers','当前讲义 · 切换原有批注',toggle)
    this.addCommand({id:'pair-ink',name:'当前讲义 · 从移动前的位置补齐笔迹副本',
      checkCallback:check=>{
        const f=active(), old=this.moves.get(f?.path)
        if(!old)return false
        if(!check)this.restore(old,f.path)
        return true
      }})
    this.registerEvent(this.app.vault.on('rename',(f,before)=>{
      if(f.extension?.toLowerCase()!=='pdf')return
      const origin=this.moves.get(before) || before
      this.moves.delete(before)
      this.moves.set(f.path,origin)
      if(this.choices.has(before) || before.split('/').pop()===grammar){
        this.choices.set(f.path,this.choices.get(before) ?? true)
        this.choices.delete(before)
        this.persist()
      }
      this.update()
    }))
    this.registerEvent(this.app.workspace.on('active-leaf-change',()=>this.update()))
    this.registerEvent(this.app.workspace.on('file-open',()=>this.update()))
    this.registerInterval(window.setInterval(()=>this.update(),480))
    this.app.workspace.onLayoutReady(()=>this.update())
  }
  async persist(){
    try{await this.saveData({choices:[...this.choices]})}
    catch{new Notice('当前显示已切换，偏好未能保存')}
  }
  async restore(before,after){
    const adapter=this.app.vault.adapter
    try{
      if(typeof adapter.getBasePath!=='function')throw Error('只支持电脑本地仓库')
      if(await adapter.exists(after+'.ink.json'))throw Error('当前位置已有笔迹，已保留两端文件')
      if(!await confirmPair(this.app,before,after))return
      if(this.moves.get(after)!==before)throw Error('讲义位置已变化，请重新核对')
      await pair(adapter.getBasePath(),before,after)
      this.moves.delete(after)
      new Notice('已校验副本，请等待同步后重开讲义')
    }catch(e){new Notice('未确认笔迹配对。'+(e.code?'请核对原位置和同名文件':e.message))}
  }
  update(){
    if(!this.records)return
    const keep=new Set()
    const problem=()=>{
      if(!this.warned){this.warned=true;new Notice('当前 PDF 视图暂不支持隐藏批注，已保留原显示')}
    }
    for(const leaf of this.app.workspace.getLeavesOfType('pdf')){
      const v=leaf.view
      if(v?.file&&clean(v.file,this.choices)&&v.containerEl?.isConnected){
        try{renderView(v,this.records,keep,problem)}catch{problem()}
      }
    }
    for(const [el,s] of this.records)if(!keep.has(el)){this.records.delete(el);dispose(s)}
  }
  onunload(){
    const records=this.records
    this.records=null
    if(records){for(const s of records.values())dispose(s);records.clear()}
  }
}
module.exports=ShelfCompanion
module.exports.testing={clean,viewerOf,renderView,dispose,pair}
