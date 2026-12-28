// Offline JS smoke test. Set SUBJECT_CHROMIUM to a local headless shell executable,
// SUBJECT_PLAYWRIGHT to the local playwright-core directory. Pass the generated asset root.
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {join} from 'node:path'
import {createRequire} from 'node:module'
import {fixtures} from './fixtures.mjs'

assert.equal(process.argv.length,3,'node tools/subject-web/smoke.mjs <subjectWebAssets>')
const {chromium}=createRequire(import.meta.url)(process.env.SUBJECT_PLAYWRIGHT || 'playwright-core')
const browser=await chromium.launch({executablePath:process.env.SUBJECT_CHROMIUM,headless:true,
  args:['--disable-background-networking','--host-resolver-rules=MAP * ~NOTFOUND']})
const base='https://subject.invalid/'
const context=await browser.newContext({offline:true,serviceWorkers:'block',viewport:{width:800,height:1050}})
const errors=[], navigations=[]
async function load(id, data=fixtures[id], hosted=false) {
  const page=await context.newPage()
  page.setDefaultTimeout(4500)
  page.on('dialog',async d=>{errors.push('Unexpected dialog '+d.type());await d.dismiss()})
  page.on('popup',()=>errors.push('Unexpected window'))
  page.on('pageerror',error=>errors.push(id+': '+error.stack))
  page.on('console',msg=>{ if(msg.type()==='error'&&!msg.text().includes('sxxy-subject:')) errors.push(id+': '+msg.text()) })
  let formulaRequests=0
  page.formulaRequests=()=>formulaRequests
  const session=await context.newCDPSession(page)
  await session.send('Page.enable')
  session.on('Page.frameRequestedNavigation',({url})=>navigations.push(url))
  const islands=Object.entries(data).map(([key,item])=>'<script type="application/json" id="sw-'+key+'">'+
    JSON.stringify(item).replaceAll('<','\\u003c')+'</script>').join('\n')
  await page.route('**/*',route=>{
    const file=route.request().url().slice(base.length)
    const formula = id==='math' && /^formula\/dist\/(katex\.min\.(?:js|css)|contrib\/auto-render\.min\.js|fonts\/KaTeX_[A-Za-z0-9_-]+\.woff2)$/.test(file)
    const type=formula ? (file.endsWith('.woff2')?'font/woff2':file.endsWith('.js')?'application/javascript':'text/css') :
      ({'app.js':'application/javascript','app.css':'text/css','index.html':'text/html'})[file]
    if (!route.request().url().startsWith(base)||!type) {
      errors.push('Non-local request '+route.request().url())
      return route.abort()
    }
    if (formula) {
      formulaRequests++
      const asset = new URL('../formulas/node_modules/katex/'+file.slice('formula/'.length),import.meta.url)
      return route.fulfill({body:readFileSync(asset),contentType:type})
    }
    let body=readFileSync(join(process.argv[2],'subject-web',id,file),'utf8')
    if(file==='index.html') {
      assert.equal(body.split('<!--SUBJECT_DATA-->').length,2)
      assert.ok(body.includes("connect-src 'none'"))
      body=body.replace('<!--SUBJECT_DATA-->',()=>(hosted?'<span id="sx-host" hidden></span>':'')+islands)
    }
    return route.fulfill({body,contentType:type+'; charset=utf-8'})
  })
  await page.goto(base+'index.html')
  assert.equal(await page.locator('#modes').count(),0)
  // This is also the native first-paint check. It must hold by onPageFinished.
  assert.ok(await page.evaluate(()=>!!document.querySelector('#root .sw-view > *, #root [role=alert]')),id+' blank')
  if(hosted)await page.evaluate(()=>{
    const pair=new MessageChannel()
    window.calls=[]
    let handle=0
    const cards=new Map()
    pair.port1.onmessage=event=>{
      const req=JSON.parse(event.data)
      window.calls.push(req)
      const data=req.op==='open'?{handle:++handle,key:req.key,hand:req.key.startsWith('math/'),title:'样本',actions:[1,2,3].map(n=>({id:'rate:'+n,label:n===3?'示例评分':'评价'+n,rating:true}))}:
        req.op==='list'?{total:1,items:[{key:'sample/1',name:'示例题目',kind:'题目'}]}:
        {saved:true,status:'测试',message:'已在本机保存'}
      if(req.op==='open')cards.set(handle,req.key)
      if(req.op==='submit')req.key=cards.get(req.handle)
      pair.port1.postMessage(JSON.stringify({id:req.id,data}))
    }
    window.postMessage('sxxy:1',location.origin,[pair.port2])
  })
  return page
}
const settle=page=>page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(()=>resolve()))))
const button=(p,name)=>p.getByRole('button',{name,exact:true}).first()
const click=async(p,selector)=>{
  await (typeof selector==='string'?p.locator(selector).first():selector).click()
  await settle(p)
}
const tab=async(p,entry,reader)=>{
  const context={entry,reader}
  if(entry==='错题本'){
    await tab(p,'错题复习')
    return click(p,'.ybt-tab:has-text("错题本")')
  }
  await p.evaluate(detail=>window.dispatchEvent(new CustomEvent('sx-open',{detail})),context)
  await settle(p)
}
const shown=async(p,text)=>assert.ok((await p.locator('body').innerText()).includes(text),'Missing '+text)
async function pdf(p,selector,expected,kind='pdf') {
  const count=navigations.length
  await click(p,selector)
  assert.deepEqual(navigations.slice(count),['sxxy-subject://'+kind+'/0/'+expected])
}
async function rotate(p,selector) {
  const handle=await p.locator(selector).first().elementHandle()
  for (const [width,height] of [[1080,680],[660,960]]) {
    await p.setViewportSize({width,height})
    await settle(p)
    assert.ok(await handle.evaluate(el=>el.isConnected&&el.getClientRects().length>0),selector+' lost on resize')
    assert.ok(await p.locator('#root').evaluate(el=>el.scrollWidth<=el.clientWidth+2),'Horizontal overflow')
  }
}
async function clean(p) {
  await settle(p)
  assert.equal(await p.locator('iframe,object,embed,form,script[type="application/json"],[onerror],a[href]').count(),0)
  assert.ok(await p.evaluate(()=>!window.injected&&!document.cookie&&!localStorage.length&&!sessionStorage.length))
  assert.equal(p.url(),base+'index.html')
  assert.deepEqual(errors,[])
  await p.close()
}

const flows={
  async zh(p){
    await shown(p,'测试篇目1')
    await click(p,button(p,'单篇背诵 测试篇目1'))
    await click(p,'button:has-text("显示原文")')
    await shown(p,'示例一。')
    await rotate(p,'.wb-reading-body')
    await click(p,button(p,'看完本轮'))
    await shown(p,'未记录学习结果')
    await click(p,button(p,'查看排期'))
    await p.locator('.wb-plan-filters input').fill('篇目2')
    await p.locator('.wb-catalog-row').filter({hasText:'测试篇目2'}).waitFor()
    assert.equal(await p.locator('.wb-catalog-row').count(),1)
    await click(p,'.wb-catalog-row button')
    await shown(p,'示例二。')
    assert.equal(await p.locator('.wb-check,.wb-rate-btn').count(),0)
  },
  async en(p){
    const act=name=>'[data-action="'+name+'"]'
    await click(p,act('read-cards'))
    await click(p,act('read-show'))
    await shown(p,'示例释义')
    assert.equal(await p.locator('[data-action="read-score"],[data-action="read-level"]').count(),0)
    await click(p,act('read-skip'))
    await shown(p,'example')
    await click(p,act('read-paper'))
    assert.ok(await p.locator('input[data-answer]').evaluate(n=>n.readOnly))
    await pdf(p,'[data-action="read-open"][data-value="3"]','3')
    for (const view of ['dashboard','priority','backlog','library']) await click(p,'.yg-nav-btn[data-view="'+view+'"]')
    const search=p.locator('#yg-search-library')
    await search.fill('sample')
    await rotate(p,'#yg-search-library')
    assert.equal(await search.inputValue(),'sample')
    await click(p,act('open-detail'))
    await shown(p,'词义0')
    await click(p,'[data-view="today"]')
    await click(p,act('start-bucket'))
    await click(p,act('start-recall'))
    await click(p,act('reveal'))
    await shown(p,'只读练习')
    await click(p,act('rate'))
    await shown(p,'已浏览')
    await click(p,act('reveal'))
    await click(p,act('rate'))
    await shown(p,'第 2 / 2 族')
  },
  async math(p){
    await shown(p,'还有 1 道题等你')
    assert.deepEqual(await p.locator('.ybt-tab span:first-child').allTextContents(),['今日','学习','看板','错题本','记忆','收件箱'])
    assert.equal(await p.locator('#modes').count(),0)
    for(const text of ['看板','记忆','收件箱','学习','今日']){
      await click(p,'.ybt-tab:has-text("'+text+'")')
      assert.equal(await p.locator('#root [role=alert]').count(),0)
    }
    await click(p,'.ybt-batch-custom')
    await click(p,'.ybt-batch-chip:has-text("5 道")')
    await tab(p,'数学题卡')
    await pdf(p,'.mq-q','3/250000/500000')
    await pdf(p,button(p,'看续页'),'4')
    await click(p,button(p,'查找学习块或题号'))
    await p.locator('.mq-input input').fill('示例主题')
    await pdf(p,'.mq-hit','3/250000/500000')
    assert.equal(p.formulaRequests(),0)
    await tab(p,'错题本')
    const filter=p.locator('.ybt-lib-search')
    await filter.fill('不存在')
    await p.locator('.ybt-empty').waitFor()
    await click(p,button(p,'清空筛选'))
    await p.locator('.ybt-select').first().selectOption('单元甲')
    await click(p,'.ybt-row-lib')
    await rotate(p,'.sw-modal')
    await shown(p,'测试题面')
    await p.locator('.ybt-modal-body .katex').first().waitFor()
    assert.ok(p.formulaRequests()>=3)
    await shown(p,'测试解析')
    await click(p,'.sw-close')
    await tab(p,'数学题卡',{index:0,p:4,total:6})
    await shown(p,'本页找题')
    assert.equal(await p.locator('.mq-pager input').inputValue(),'4')
    await click(p,'.mq-here')
    await shown(p,'PDF 4')
    await click(p,button(p,'返回题目'))
    await tab(p,'数学题卡',{index:0,p:6,total:6})
    assert.ok(await button(p,'下一页').isDisabled())
    await tab(p,'错题本')
    assert.equal(await p.locator('.ybt-select').first().inputValue(),'单元甲')
  },
  async bio(p){
    await pdf(p,'.cq-chip','3/250000/500000')
    await click(p,'.cq-chip:has-text("文字题")')
    await shown(p,'纯文本示例')
    await click(p,'.sw-close')
    await tab(p,'课程安排')
    await click(p,button(p,'下一学习日'))
    await click(p,'.taskcontent')
    await shown(p,'第二天示例')
    await pdf(p,button(p,'按轮打开生物题卡'),'3/250000/500000','jump')
    await shown(p,'第二天示例')
    await tab(p,'教材书架')
    const search=p.locator('.query input')
    await search.fill('检索词')
    await rotate(p,'.hitblock')
    assert.equal(await search.inputValue(),'检索词')
    await pdf(p,button(p,'原书定位 ↗'),'1')
    await click(p,'.hitblock .plain')
    await shown(p,'检索词')
  },
  async chem(p){
    await shown(p,'化学自习室')
    assert.ok(await p.locator('.ch-plate stop').first().getAttribute('stop-color'))
    for(const name of ['学习看板','背诵看板','练习与错题','全科进度','资料库','首页']){
      await click(p,p.locator('.ch-nav').getByText(name))
      assert.ok(await p.locator('.cx-content').isVisible())
      if(name==='全科进度') await click(p,button(p,'整卷记录'))
      if(name==='资料库') await pdf(p,'.cx-archive .cx-row','1')
    }
    await click(p,'button:has-text("样例资料")')
    await pdf(p,'.cx-reader button:has-text("打开原书 PDF")','3')
    await click(p,'.cx-reader header button')
    await click(p,'.ch-start')
    await click(p,'button:has-text("必背与用法")')
    await click(p,'.cx-tabs button:has-text("遮背")')
    await click(p,'[data-reveal="all"]')
    await shown(p,'按 1–4 评价')
    await click(p,'.cx-tabs button:has-text("做题")')
    const draft=p.locator('.cx-answerbook textarea')
    await draft.fill('本次临时作答')
    await rotate(p,'.cx-answerbook textarea')
    assert.equal(await draft.inputValue(),'本次临时作答')
    await click(p,'button:has-text("核对思路")')
    await shown(p,'合成解析')
    await pdf(p,button(p,'打开化学题卡'),'3/250000/500000','jump')
    await tab(p,'化学题卡')
    await pdf(p,'.cq-chip','3/250000/500000')
    await tab(p,'化学学习台')
    assert.equal(await draft.inputValue(),'本次临时作答')
  }
}

async function submissions(p,count){
  await p.waitForFunction(n=>window.calls.filter(r=>r.op==='submit').length>=n,count).catch(async e=>{
    console.error(errors,await p.evaluate(()=>[window.calls,document.body.innerText.slice(-180)]));throw e
  })
  return p.evaluate(()=>window.calls.filter(r=>r.op==='submit').map(r=>[r.key,r.action,r.text]))
}
async function hostedFlows(){
  const zh=await load('zh',fixtures.zh,true)
  await click(zh,button(zh,'单篇背诵 测试篇目1'))
  await click(zh,'button:has-text("显示原文")')
  await click(zh,'.wb-rate-btn')
  assert.deepEqual((await submissions(zh,1))[0].slice(0,2),['zh/s1','rate:1'])
  assert.equal(await zh.locator('[role=alert]').count(),0)
  await clean(zh)
  const chem=await load('chem',fixtures.chem,true)
  await click(chem,'.ch-start')
  await click(chem,'.ch-task .ch-check')
  assert.equal((await submissions(chem,1))[0][1],'retell:1')
  await click(chem,'button:has-text("必背与用法")')
  await click(chem,'.cx-star')
  assert.equal((await submissions(chem,2))[1][1],'mark:1')
  await click(chem,'.cx-tabs button:has-text("遮背")')
  await click(chem,'[data-reveal="all"]')
  await click(chem,'.cx-rates button')
  assert.equal((await submissions(chem,3))[2][1],'rate:1')
  await click(chem,'.cx-tabs button:has-text("做题")')
  await click(chem,'button:has-text("核对思路")')
  await click(chem,button(chem,'待订正'))
  assert.equal((await submissions(chem,4))[3][1],'result:2')
  await clean(chem)
  const en=await load('en',fixtures.en,true)
  for(const action of ['read-cards','read-show','read-score','read-paper'])
    await click(en,'[data-action="'+action+'"]')
  await en.locator('input[data-answer]').fill('BA')
  await click(en,'[data-action="read-sendPaper"]')
  assert.deepEqual(await submissions(en,2),[['reading/demo/1/0','rate:1',''],['paper/demo/1/A','paper','BA']])
  await click(en,'[data-view="today"]')
  for(const action of ['start-bucket','start-recall','reveal','rate'])
    await click(en,'[data-action="'+action+'"]')
  assert.equal((await submissions(en,3))[2][0],'word/sample')
  await clean(en)
  const wk=await load('en',{...fixtures.en,pending:[{key:'weekly/1/0',action:'rate:3',day:'2026-12-28',at:'2026-12-28T01:00:00Z'}],weekly:{lessons:[{no:1,docs:[],items:[
    {word:'sample',type:0,source:'',sense:'示例',ex:'A sample.',zh:'示例',legacy:[]}
  ]}]}},true)
  await shown(wk,'词族学习')
  await clean(wk)
  const math=await load('math',fixtures.math,true)
  await tab(math,'错题本')
  await click(math,'.ybt-row-lib')
  await click(math,button(math,'现在复习'))
  const canvas=math.locator('.sp-paper')
  await canvas.scrollIntoViewIfNeeded()
  const at=await canvas.boundingBox()
  await math.mouse.move(at.x+35,at.y+35)
  await math.mouse.down()
  await math.mouse.move(at.x+80,at.y+63,{steps:5})
  await math.mouse.up()
  await math.waitForFunction(()=>window.calls.some(q=>q.op==='draft'&&q.ink[0]?.p.length>2))
  await click(math,'.ybt-review-answer-btn')
  await shown(math,'测试解析')
  await click(math,'.ybt-grade.grade-3')
  await shown(math,'本轮完成')
  assert.equal((await submissions(math,1))[0][0],'math/'+fixtures.math.cards[0][0])
  await clean(math)
  for(const code of ['bio','physics']){
    const p=await load(code,fixtures[code]||{},true)
    if(code==='bio')await tab(p,'生物复习')
    await click(p,button(p,'示例评分'))
    await submissions(p,1)
    await clean(p)
  }
  console.log('Six HTML plugins: interactive message-port submissions OK')
}
async function directLaunch() {
  for(const [code,entry,sel] of [
    ['math','错题复习','.ybt-hero'],['math','数学笔记','.mn-note-card'],['zh','语文背诵','.wb-root'],['en','忆构词族','.yg-root'],
    ['bio','生物复习','.sp-shell'],['physics','物理讲义','.sp-shell'],['bio','课程安排','.taskcontent'],
    ['bio','教材书架','.query input'],['chem','化学学习台','.ch-start']
  ]){
    const p=await load(code,{...fixtures[code],context:{entry}},true)
    await p.locator(sel).first().waitFor()
    assert.equal(await p.locator('#modes,.chem-jump').count(),0)
    assert.equal(await p.locator('#root').evaluate(el=>el.getBoundingClientRect().top),0)
    assert.equal(await p.evaluate(()=>window.calls.some(c=>c.op==='submit'||c.op==='draft')),false)
    await clean(p)
  }
  const data={...fixtures.math,context:{entry:'错题复习'},
    marks:[['数学/错题/marks/demo.md','---\ntitle: 测试标记\nstatus: open\n---\n复习示例']],
    inbox:[['数学/错题/inbox/demo.md','---\ntitle: 测试候选\n---\n</script><script>window.injected=true</script>']],
    pending:[{key:'math/'+fixtures.math.cards[0][0],action:'rate:3',day:new Date().toLocaleDateString('sv-SE')}]
  }
  const m=await load('math',data,true)
  await shown(m,'今天的错题清完了')
  await click(m,'.ybt-tab:has-text("记忆")')
  await shown(m,'测试标记')
  await click(m,'.ybt-mark-done-btn')
  assert.equal((await submissions(m,1))[0][1],'mark-done')
  await click(m,'.ybt-tab:has-text("收件箱")')
  await click(m,'.ybt-inbox-candidates .ybt-row')
  await shown(m,'window.injected=true')
  await clean(m)
  for(const [code,entry] of [['math','数学题卡'],['bio','生物题卡'],['chem','化学题卡']]){
    const context={entry,reader:{index:0,p:3,total:6}}
    const p=await load(code,{...fixtures[code],context,floating:true})
    await p.setViewportSize({width:358,height:536})
    await settle(p)
    const input=p.locator('.mq-pager input')
    assert.equal(await input.inputValue(),'3')
    await p.evaluate(c=>window.postMessage('sx-page:'+JSON.stringify(c),location.origin),{entry,reader:{index:0,p:4,total:6}})
    await p.waitForFunction(()=>document.querySelector('.mq-pager input')?.value==='4')
    assert.equal(await p.locator('.ybt-host,.sp-shell,#modes').count(),0)
    assert.ok(await p.locator('#root').evaluate(el=>el.scrollWidth<=el.clientWidth+1))
    await clean(p)
  }
  const notes=await load('math',{...fixtures.math,context:{entry:'数学笔记'}},true)
  await click(notes,button(notes,'打开笔记'))
  await shown(notes,'示例板书')
  await click(notes,'.mn-detail-tab:has-text("记忆卡")')
  await shown(notes,'示例问题')
  await click(notes,button(notes,'显示答案'))
  await shown(notes,'示例解答')
  await click(notes,button(notes,'会了'))
  assert.equal((await submissions(notes,1))[0][0],'memory/'+fixtures.math.notes[0][0]+'/0')
  await clean(notes)
  console.log('Nine direct entries, notes, pending review, marks, inbox and floating PDF page updates OK')
}
async function compatibility() {
  // tools/study_sample.py 0.7. Only the two static maps and their scanned books
  // are supplied. Neither the desktop workspace nor any learning state is required.
  for (const [subject, folder, id, course] of [
    ['bio','生物语文/生物题库','b1','细胞'], ['chem','化学','c1','溶液']
  ]) {
    const path=folder+'/样本讲义.pdf'
    const target=(key,p)=>({path,p,g:course,t:key,key,anchor:[.1,.15]})
    const rows=[{id,course,topic:'基础辨析',lesson:'第一讲',no:1,
      learn:[target('L1',1)],do:[target('A1',2)]}]
    const p=await load(subject,{books:[path],[subject]:{rows}})
    if (subject==='chem') {
      await shown(p,'src/chem/course.local.json')
      await tab(p,'化学题卡')
    } else {
      await tab(p,'课程安排')
      await shown(p,'atlas/plan.json')
      await tab(p,'教材书架')
      await shown(p,'atlas/shelf.json')
      await tab(p,'生物题卡')
    }
    await shown(p,'基础辨析')
    await shown(p,course+' · 第1轮')
    assert.doesNotMatch(await p.locator('.chem-jump').innerText(),/undefined|null|NaN/)
    await click(p,button(p,'听课 · 讲义'))
    await pdf(p,'.cq-chip:has-text("L1")','1/100000/150000')
    await click(p,button(p,'做题'))
    await pdf(p,'.cq-chip:has-text("A1")','2/100000/150000')
    await click(p,button(p,'查找轮次'))
    await p.locator('.cq-choose input').fill('A1')
    assert.equal(await p.locator('.cq-row').count(),1)
    await click(p,'.cq-row')
    await shown(p,'A1')
    await clean(p)
  }
  // Same minimal row as SubjectCatalogTest. Native indexes don't require the
  // desktop names table, group names, lesson numbers or round ids.
  const compact = {rows:[{topic:'主题',do:[{t:'A1',path:'生物/book.pdf',p:3}],learn:[]}]}
  const bio = await load('bio',{books:['生物/book.pdf'],bio:compact})
  await shown(bio,'主题')
  await pdf(bio,'.cq-chip','3')
  await click(bio,button(bio,'查找轮次'))
  await bio.locator('.cq-choose input').fill('A1')
  await click(bio,'.cq-row')
  await shown(bio,'A1')
  await clean(bio)
  const brief = {rows:[{topic:'单项',learn:[{key:'L1',text:'只有讲义'}]},
    {topic:'下一轮',do:[{t:'文字题',text:'只读题面'}]}]}
  const text = await load('bio',{bio:brief})
  await click(text,'.cq-chip')
  await shown(text,'只有讲义')
  await click(text,'.sw-close')
  await click(text,button(text,'下一轮'))
  await click(text,'.cq-chip')
  await shown(text,'只读题面')
  await clean(text)
  const chem = await load('chem',{chem:compact})
  await tab(chem,'化学题卡')
  await click(chem,'.cq-chip')
  await shown(chem,'未找到唯一的本机原书')
  await clean(chem)
  console.log('Compact native biology and chemistry indexes, single-phase and text-only cards OK')
}

async function degraded() {
  for (const id of Object.keys(fixtures)) {
    const empty=await load(id,{dark:true})
    await empty.locator('.sw-status[role=alert]').waitFor()
    assert.ok(await empty.locator('body.theme-dark').count())
    await clean(empty)
  }
  const count=navigations.length
  const math=structuredClone(fixtures.math)
  math.math.items['11'].p=1e100
  const m=await load('math',{...math,context:{entry:'数学题卡'}})
  await m.locator('.sw-status[role=alert]').waitFor()
  await tab(m,'错题本')
  await shown(m,'测试题面')
  await clean(m)

  const chem=await load('chem',{chem:fixtures.chem.chem,'course-error':true,books:[]})
  await tab(chem,'化学题卡')
  await click(chem,'.cq-chip')
  await shown(chem,'未找到唯一的本机原书')
  await clean(chem)
  const partial=structuredClone(fixtures.chem)
  delete partial.course.pages
  const reader=await load('chem',partial)
  await click(reader,'button:has-text("样例资料")')
  await shown(reader,'缺少有效的原页定位')
  await click(reader,'.cx-reader header button')
  await shown(reader,'化学自习室')
  await clean(reader)
  const stopped=await load('math')
  await tab(stopped,'错题本')
  await click(stopped,'.ybt-row-lib')
  await stopped.evaluate(()=>window.dispatchEvent(new Event('error')))
  await stopped.locator('.sw-status[role=alert]').waitFor()
  assert.equal(await stopped.locator('.sw-shade').count(),0)
  await tab(stopped,'数学题卡')
  await stopped.locator('.mq-q').first().waitFor()
  await clean(stopped)
  const bio=await load('bio',{days:fixtures.bio.days,'shelf-error':true})
  await shown(bio,'src/chem/biology.local.json')
  await tab(bio,'课程安排')
  await shown(bio,'示例安排')
  await tab(bio,'教材书架')
  await shown(bio,'教材书架资料不可用')
  await tab(bio,'课程安排')
  await shown(bio,'示例安排')
  await clean(bio)

  const en=await load('en',{...fixtures.en,readingState:{edition:'other'}})
  assert.equal(await en.locator('[data-action="read-cards"]').count(),0)
  await click(en,'.yg-nav-btn[data-view="library"]')
  await shown(en,'sample')
  await clean(en)
  const zh=structuredClone(fixtures.zh)
  zh.library.chinese.items[0].title='</script><script>window.injected=true</script>'
  const z=await load('zh',zh)
  await shown(z,'window.injected=true')
  await clean(z)
  assert.equal(navigations.length,count)
  console.log('Missing data, malformed input, isolated tabs, inert markup and absent PDF OK')
}
try {
  for (const [id,flow] of Object.entries(flows)) {
    const p=await load(id)
    try {
      await flow(p)
      await clean(p)
      console.log(id+' original UI, resize and interaction OK')
    } catch (e) {
      console.error(id,errors)
      throw e
    }
  }
  await hostedFlows()
  await directLaunch()
  await compatibility()
  await degraded()
  assert.equal(navigations.length,16)
} finally { await browser.close() }
