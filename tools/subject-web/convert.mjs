// Reviewed line intervals are 1-based and inclusive. build.mjs verifies the complete
// normalized files before extracting anything. A shifted interval never applies silently.
export function transform(s) {
  function edit(name, fn) {
    const lines = s[name].split('\n')
    const take = (...runs) => runs.map(run => typeof run === 'string' ? run :
      lines.slice(run[0]-1, run[1]).join('\n')).join('\n')
    s[name] = fn(take)
  }
  const chem = (file, fn) => edit('src/chem/' + file, fn)
  const ui = (file, fn) => edit('src/ui/' + file + '.tsx', fn)
  const host = "import {read,notify,openPdf,books,memory,showText} from '../../host.js'"

  // JSX from the desktop build assumes compat's SVG attribute normalization.
  // Standalone Preact uses setAttribute directly, including for gradient stops.
  for (const file of ['plate.tsx','instruments.tsx','figures.tsx']) {
    chem(file,t=>t([1]).replace(/\b(?:clipPath|fontFamily|fontSize|fontWeight|stopColor|stopOpacity|strokeDasharray|strokeLinecap|strokeLinejoin|strokeOpacity|strokeWidth|textAnchor)(?==)/g,
      name=>name.replace(/[A-Z]/g,c=>'-'+c.toLowerCase())))
  }

  // App, original planning policy and recitation widgets. Keep the source's scope
  // and rules projection. The Store has no Obsidian adapter or save implementation.
  edit('src/app.tsx', t => t([2,7],[15,15],[39,71],[83,90],[110,130],[132,147],
    [149,193],[202,227],[229,230],[232,233]))
  edit('src/storage.ts', t => t([2,3],[5,5],[7,9],[17,57],[85,145],[180,190],
    'init(library, state, rules) {',
    '  this.library = library; this.state = normalizeLoadedState(state);',
    '  try { this.rules = parseRules(JSON.stringify(rules), library.chinese.items) }',
    '  catch { this.rulesError = "语文安排不可用，仅显示本地排期。" }',
    '}',
    // Presentation preferences are ephemeral. Ratings use the scoped bridge below.
    'mutate(change) { const settings = {...this.state.settings}; change({settings});',
    '  this.state = {...this.state, settings}; this.emit() }',
    '}'))
  edit('src/logic/chinese.ts', t=>t([1]).replace('crypto.randomUUID()', "String(state.chinese.events.length)"))
  const bridge = "import {enabled,mark as submitAction} from '../../portal.js'"
  ui('zh-recite', t => t(bridge,[1,58],[60,71],[74,83],[85,91],
    [121,124],'await submitAction("zh/"+item.id,"rate:"+rating);',
    'const saved=submitChineseRating(state,item,rating,at,durationMs);',
    [127,157],[159,162],[165,165],[173,201])
    .replace('disabled={saving} onClick={() => void rate','disabled={saving||!currentSched} onClick={() => void rate')
    .replace('onToggleMark={readOnly ? undefined : toggleMark} interactive={!readOnly}', 'interactive={false}')
    .replace('window.speechSynthesis?.cancel();','')
    .replace('{articleShown && !readOnly && <section', '{enabled && articleShown && !readOnly && <section')
    .replace('{readOnly && <div class="zh-backtrack">','{(readOnly||!enabled) && articleShown && <div class="zh-backtrack">')
    .replaceAll('朗读与标注','原文辅助').replaceAll('朗读与工具','原文辅助')
    .replace(" : '各篇已按你的评价更新，下次复习时间见下方。'"," : enabled?'评价已保存在本机，复习日期为预计时间。':'未记录学习结果'"))
  ui('zh-passage', t => t(bridge,host,[1,26],'async function mark(ok:boolean){',[28,29],
    'try { await submitAction("segment/"+item.id+"/"+current.key,ok?"segment:ok":"segment:again") } catch(e){notify(e.message);return}',
    'const state=store.state;', [31,32],[34,66]).replace('crypto.randomUUID()','String(Date.now())')
    .replace('checking && shown && !masked','enabled && checking && shown && !masked'))
  ui('zh-today', t => t([1]).replace('安排新篇','查看排期')
    .replace('仅今天 · {scopeLabel}','仅本次浏览 · {scopeLabel}'))
  ui('zh-home', t => t([1,57],[64,76],[81,86],[88])
    .replace(/<button type="button" class=\{.wb-check .*?<\/button>/,'')
    .replace(/<button class="wb-icon-btn is-small" disabled=\{activeVolume===ALL\}.*?<\/button>/,'')
    .replace('切换分册可编辑','切换分册可查看')
    .replace('勾选未学篇目，安排到${dayLabel}。已学篇目可直接预览。','可预览本册篇目。排期请在对应科目的练习页处理。')
    .replace('勾选新篇，或使用「补至」自动挑选。','当天没有已安排的新篇。'))
  // Keep desktop search, page lookup, duplicate/continuation targets and pager.
  // No floating-window drag handlers or optimistic page changes before confirmation.
  const originalPanel=s['src/chem/math-panel.tsx'].split('\n')
  chem('math-panel.tsx', t=>t([2,2],[4,4],
    "import {read as input, memory,actualPage} from '../../host.js'",
    "import {Pager,usePages} from './pager.tsx'","const raw = input('math')",
    [6,28],[75,115],
    'useLayoutEffect(()=>{',
    ' if(!reader || !local.length)return;',
    ' const match=local.find(h=>h.row===row&&h.key===key&&h.alias===alias)||local[0];',
    ' select(match,false);',
    '},[reader?.path,reader?.p]);',
    [116,122],[125,127],'    }).finally(()=>{if(serial.current===request)wait(false)});',
    [130,154],[164,178],[197,200],[206,209],
    [222,247],
    '        {icon("search","查找学习块或题号",catalog)}</div>',
    [248,269],[271,279],'      {reader&&<Pager page={reader} turn={turn}/>}',[281,286],[288,289])
    .replaceAll('localStorage','memory')
    .replace('else fold(!mini)','else menu(false)')
    .replace('page,latest,sync','page,latest')
    .replace('open(q,q)','open(q)').replace('open(r,r)','open(r)')
    .replace('!sibling(1))}</div>', '!sibling(1))}')
    .replace('<div class="mq-input">','<div class="mq-input">{icon("left","返回题目",catalog)}')
    .replace('<div class="mq-page-head">','<div class="mq-page-head">{icon("left","返回题目",catalog)}'))
  // Both selectors share the original pager without importing mathematics data.
  // Reader state changes on resume only. No timer runs behind the PDF.
  s['src/chem/pager.tsx'] = [
    "import {useEffect,useRef,useState} from 'preact/hooks'",
    "import {actualPage} from '../../host.js'",
    ...originalPanel.slice(18,28),
    'export function usePages(){',
    ' const [page,show]=useState(actualPage),latest=useRef(page);',
    ' useEffect(()=>{const update=()=>{latest.current=actualPage();show(latest.current)};',
    ' window.addEventListener("sx-page",update);return ()=>window.removeEventListener("sx-page",update)},[]);',
    ' return {page,latest}',
    '}',
    ...originalPanel.slice(54,73)
  ].join('\n')
  chem('math-model.ts',t=>t([1,81]))
  chem('jump-model.ts', t=>t([1]).replace("return r.course+' · 第'+r.no+'轮'", "return r.no?r.course+' · 第'+r.no+'轮':r.course"))
  chem('jump.tsx', t => t([3,3],[5,5],[7,7],
    "import {Pager,usePages} from './pager.tsx'",
    "import {clock} from './model.ts'",host,
    "let segments = new Map(); try { segments=new Map(read('course',null)?.lessons.flatMap(l=>l.rounds.map(r=>[r.id,r.segments||[]]))) } catch {}",
    [15,25],
    "function preview(app,t){ showText(t.t,t.text || '当前资料没有可用的题面或原书定位。') }",
    [50,54],"const isBio=state.subject==='bio';",[59,95],
    'useEffect(()=>{',
    ' if(!page||!state.visible)return;',
    ' const matches=t=>t?.path===page.path&&(t.p===page.p||(t.span&&t.p+1===page.p));',
    ' if(matches(marked))return;',
    ' for(const h of [r,...book.rows.filter(h=>h.id!==r.id)])for(const p of [phase,phase==="do"?"learn":"do"]){',
    '  const i=h[p].findIndex(matches);if(i<0)continue;',
    '  reset();expand(more(h[p][i]));update({id:h.id,phase:p,last:{...value.last,[h.id+"-"+p]:i}});return',
    ' }',
    '},[page?.path,page?.p]);',
    [109,119],[130,140],[155,158],[160,168],[170,184],
    [189,190],'</header>',[201,215],
    '{!shown.length&&<p class="cq-muted">本轮没有这一类题卡，可切换讲义或做题。</p>}',[216,244],[246,247]).replace('{badge}<button','<button').replace('else if(!value.small)mini()','else reset()')
    .replace('function Selector({', 'export function Selector({book,')
    .replace('validBiologyPdf(page.path)', 'books.includes(page.path)')
    .replace('page,sync,latest','page,latest')
    .replace('>第{h.no}轮</button>', ">{h.no?'第'+h.no+'轮':h.topic}</button>")
    .replace('const p=mode||phase;', "const p=mode||(ch[phase].length?phase:phase==='do'?'learn':'do');")
    .replace("book.names[r.stage]+' · '+r.lesson", "[book.names[r.stage],r.lesson].filter(Boolean).join(' · ')")
    .replace('{r.stage} · {book.names[r.stage]}', "{[r.stage,book.names[r.stage]].filter(Boolean).join(' · ')}")
    .replace('{h.stage}　{book.names[h.stage]}', "{[h.stage,book.names[h.stage]].filter(Boolean).join('　')}")
    .replace('entry(r.id).round.segments', '(segments.get(r.id)||[])'))
  chem('course.ts', t => t(host,"const raw = read('course')",[2])
    .replace("entries.get('x0-1')!", "entries.get('x0-1')??entries.values().next().value"))
  chem('exercises.ts', t => t([4,16],'   const inline = undefined;', [18,18],[20])
    .replace('[...pool,...partsFor(round,pool),...variants(round.id)]','pool'))
  // Timed exams depend on an embedded desktop viewer and private split-paper data.
  // Keep the original topic plan and synced whole-paper history.
  chem('program.tsx', t => t([1,9],[11,25],'if (!l) return [];',[26,97],'</>',[106,106],
    [119,120],[123,123],[137,137],[155,165])
    .replace('dests.map(', 'dests.filter(([id])=>entry(id).round.id===id).map(')
    .replace("['专题安排','湖南卷分问','限时整卷']", "['专题安排','整卷记录']")
    .replace('index===1?<SplitPaper {...props}/>:', ''))
  chem('boards.tsx', t => t([1])
    .replace('course.pages[t.src.file].name', "(course.pages?.[t.src.file]?.name || '原书')")
    .replace('听课、复述、背诵评价与练习结果会记在这里。','暂无已同步的学习记录。')
    .replace('湖南卷分问与限时整卷','整卷记录'))
  // The desktop diagnostics expect private supplementary exercises. Only show a
  // diagnostic group if every referenced exercise exists in the synced course.
  chem('assessment.ts', t => t([1,89],
    "const required=r.id==='x0-2'?items:r.id==='x1-4'?[['密度换算','题8']]:r.id==='x1-5'?[['蒸发浓缩','题6'],['混合与状态','题9']]:[];",
    "if(required.some(([,piece])=>!choose(piece))) return [];",
    "return required.map(([label,piece])=>{", [91,104],
    "if(!qs.length&&['x0-2','x1-4','x1-5'].includes(r.id))return '本地缺少部分配套题，仅显示已有练习。';",[105]))
  chem('path.ts', t => t([1]).replace("??['x0-1','x0-2'].includes(r.id)", "??false"))
  // Retain original practice actions, but never run desktop vault or inline answer code.
  chem('view.tsx', t => t("import {memory as preferences} from '../../host.js'",bridge,[1,134],
    [144,145],[148,148],'const inconsistent=false;', [151,152],
    'if(await save({kind:"problem",id:q.id,result})){',[155,159],[161,181],
    [187,196],[199,204],[210,210],[212,214],[218,218],[220,221],[223,228],
    [229,360],[361,363],'try{await logChemistry(app,event);',[369,370],
    '}catch(error){tell(error.message||"请核对化学记录后重试。");return false}',[372,448],[450])
    .replaceAll('localStorage','preferences')
    .replace('const busy=saving||!shared.loaded','const busy=!enabled||saving||!shared.loaded')
    .replace('</div>:mine?', '{mine?')
    .replace('inline?.hint||q.skill', 'q.skill')
    .replace('course.pages[q.src.file]', 'course.pages?.[q.src.file]')
    .replace('round.branches[0].cue', 'round.branches[0]?.cue')
    .replace('</div>:<><h3>核对思路</h3>{inline?<p>{inline.answer}</p>:mine?', '<h3>核对思路</h3>{mine?')
    .replace('本题未单列答案页。</p>}</>}</>}', '本题未单列答案页。</p>}</>}')
    .replace(' retention={store.state.settings.desiredRetention}', ' retention={0.9}')
    .replace('fly(false);choose(n)', 'fly(false)')
    .replace(/ <button class="cx-link" onClick=\{\(\)=>void reloadChemistry[^\n]*?<\/button>/,'')
    .replace("||'x0-2'", "||rounds.find(r=>r.id==='x0-2')?.id||rounds[0].id"))
  s['src/chem/records.ts'] = [
    host, bridge, "import {combine,parseLog,resultNames,track,selfGrade,blanks} from './model.ts'",
    "import {entry} from './course.ts'",
    "let log=combine([]), issue='';",
    "try {const text = read('log',null); if(text!==null)log=parseLog(text)}",
    "catch {issue='学习记录读取失败，仅浏览课程。'}",
    "function append(event,at){ const row={...event,at,key:'pending-'+log.list.length};log.list.push(row);log.last.set(track(row),row) }",
    "for(const row of read('pending',[])){",
    "const [type,...path]=row.key.split('/'),id=path.join('/'),[kind,n]=row.action.split(':');",
    "if(type==='problem'&&kind==='result')append({kind:'problem',id,result:resultNames[Number(n)]},row.at);",
    "if(type!=='chem')continue;",
    "if(kind==='rate'){try{const r=entry(id).round;append(selfGrade(log,r,Number(n),new Date(row.at),0.9,blanks(r).length,[]),row.at)}catch{} }",
    "else if(['listen','retell','mark'].includes(kind))append({id,kind,[{listen:'heard',retell:'done',mark:'star'}[kind]]:n==='1'},row.at);",
    "}",
    "export async function logChemistry(app,event){",
    "const {kind,id}=event;",
    "const value=kind==='problem'?'result:'+resultNames.indexOf(event.result):kind==='recall'?'rate:'+event.rating:kind+':'+Number(event[{listen:'heard',mark:'star',retell:'done'}[kind]]);",
    "await submitAction((kind==='problem'?'problem/':'chem/')+id,value);append(event,new Date().toISOString())}",
    "const snapshot={log,issue,loaded:!issue};",
    "export const registry=()=>snapshot, subscribeChemistry=()=>()=>{}, reloadChemistry=async()=>{}"
  ].join('\n')
  chem('library.tsx', t => t([1,3],host,
    "const local=books.map(path=>[path.split('/').pop(),path.split('/')[1],path]);",
    "const subjects=['全部',...new Set(local.map(row=>row[1]))];",[7,7],
    'const browse=subjects.slice(1,5);',[9,25],
    '<div>{list.slice(0,limit).map(t=><button class="cx-row" title={t.path} onClick={()=>openPdf({path:t.path,p:1})}>',
    [37,37],'</div>',[38]).replace('</a>)}','</button>)}').replace("s==='项目记录'?'学习对话与附件':s","s")
    .replace('用本机应用打开原件','用原生阅读器打开 PDF'))
  chem('reader.tsx', t => t([1,3],host,[5,11],
    'function Transcript(){return <p class="cx-muted">转写文稿仅在电脑端提供。</p>}',
    [45,45],
    'const info=course.pages?.[src.file],last=Array.isArray(info?.offsets)?info.offsets.length-1:0;',
    'const [p,set]=useState(src.page),[reveal,unlock]=useState(false);',
    'if(!info||!Number.isInteger(p)||p<1||p>last||!Number.isInteger(info.vaultOffset??0))',
    '  return <p role="alert">该资料缺少有效的原页定位，可关闭后继续浏览课程。</p>;',
    [50,50],[67,67],[80,85],
    '</div><div class="cx-stop">',
    '{hide?<button class="cx-action" onClick={()=>unlock(true)}>我已做完，查看答案</button>:',
    'info.vault?<button class="cx-action" onClick={()=>openPdf({path:info.vault,p:p+(info.vaultOffset||0)})}>打开原书 PDF ↗</button>:',
    '<p>该资料未绑定本机 PDF，可从学科题卡查找。</p>}',[94])
    .replace('course.pages[src.file].name', "(course.pages?.[src.file]?.name || '原书')"))

  // Original Atlas textbook search and course sidebar only. No personal seeds,
  // authored map scripts, embedded images, annotation links or task check-offs.
  edit('atlas/locations.mjs', t => t([73,112]))
  edit('atlas/library.jsx', t => t([1,3],[5,5],"import {read} from '../host.js'",
    "const library=read('shelf')",[9,10],[14,19],[21,33],[58,95],
    '<I n="book" s={32}/>',[97,151],[157,179],[183,197],[204,206],
    ') : null}',[231,231],[289,293])
    .replaceAll('show, target, limit','show, limit')
    .replace("prev?.doc || 'TX1'", "prev?.doc || (shelf.TX1 ? 'TX1' : Object.keys(shelf)[0])")
    .replace('prev?.pg || 13','prev?.pg || Math.min(13,shelf[doc].pages.length)')
    .replace("jump(key === 'TX1' ? 13 : key === 'T1' ? 76 : 1)", "jump(Math.min(b.pages.length,key === 'TX1' ? 13 : key === 'T1' ? 76 : 1))"))
  edit('atlas/today.jsx', t => t([1,3], "import {read} from '../host.js'",
    "const days=read('days'); let library={}; try { library=read('shelf',{})||{} } catch {}",
    "if(!Array.isArray(days)||!days.length||!days.every(d=>typeof d==='string')) throw Error()",
    [9,20],[35,42],
    [184,184],'const [day,selectDay]=useState(1);',[187,192],[202,203],
    'function choose(n){selectDay(n);expand(-1)}',[230,250],[389,393],[397,404],
    'v=false,',[406,409],[420,446],[448,449],[451,454])
    .replace('disabled={day === 30}', 'disabled={day >= days.length}')
    .replace('共 30 天','共 {days.length} 天')
    .replaceAll('library.sources.', 'library.sources?.')
    .replaceAll('.filename,','?.filename,')
    .replace('生物复习站','生物复习站 · 课程安排'))

  // Pin the original UI and memory engine. The lesson list is parsed as data from
  // the synced install. Never package it or run the Obsidian entry in a WebView.
  edit('yigou-words/main.js', t => t(
    "import {safeMarkup,read,notify} from '../host.js'",
    "import {mark,enabled} from '../portal.js'",
    "const YGWeekly=read('weekly',null)",
    [4,1012],[1020,1112],
    [1114,1266],'persist() {}',[1270,1338],
    'if (op==="sendPaper"){const answer=this.log.answers[value]||"";try{await mark("paper/"+this.pack.edition+"/"+this.day+"/"+value,"paper",answer)}catch(e){notify(e.message)}return;}',
    'if(!["show","skip","reset","score","level"].includes(op))return;',
    [1346,1346],'else {',[1361,1371],
    'try{await mark("reading/"+this.pack.edition+"/"+this.day+"/"+id,op==="score"?"rate:"+value:"level:"+value)}catch(e){notify(e.message);return}',
    [1374,1410],[1412,1412],
    '        <div class="ygr-row">${!revealed?btn("show","查看释义",true):enabled?[1,2,3].map(n=>btn("score",["","忘了","模糊","记得"][n],n===3,n)).join(""):""}${q.length>1?btn("skip","下一项"):""}</div>',
    [1418,1427],
    '          <input ${enabled?"":"readonly"} data-answer="${h(code)}" aria-label="${h(code)} 答案" autocomplete="off" spellcheck="false" placeholder="${len} 个字母" value="${h(this.log.answers[code]||"")}">${enabled?btn("sendPaper","提交",true,code):""}</div>`).join("")}',
    [1429,1429],'<details><summary>查看答案草稿</summary><pre data-answer-summary>${h(this.summary())}</pre></details>',
    [1431,1472],[1476,1648],
    'try{await saveMemory(this,x,1,"context")}catch(e){notify(e.message);return}',
    [1650,1651],[1653,1764],'revert(){return false}',[1773,1812],
    'if(this.saving)return;this.saving=true;try{await saveMemory(this,x,+arg,r.mode)}catch(err){a.notify(err.message,"error");return}finally{this.saving=false}',
    [1814,1827],
    'async function saveMemory(studio,item,score,mode){',
    'const weekly=YGWeekly.lessons.find(l=>l.no===studio.no&&l.items.some(x=>YGMemory.key(x)===YGMemory.key(item)))||YGWeekly.lessons.find(l=>l.items.some(x=>YGMemory.key(x)===YGMemory.key(item)));',
    'const key=weekly?"weekly/"+weekly.no+"/"+weekly.items.findIndex(x=>YGMemory.key(x)===YGMemory.key(item)):"word/"+item.word;',
    'await mark(key,"rate:"+score);studio.saveAnswer(item,score,mode);studio.last=null}',
    [1829,1919],
    'this.studio=YGWeekly?.lessons?.length?new YGStudio(this,YGWeekly):null;',
    [1921,1983],'save(){return Promise.resolve()}',[1997,2033],[2068,2383],
    '        ...(this.studio?[["today","今日"],["families","词族学习"],["library","记忆库"],["dashboard","记录"]]:[["today","词族"],["library","记忆库"],["priority","优先"],["backlog","积压"],["dashboard","记录"]]), ...(this.reading?[["reading","阅读"]]:[]),',
    [2385,2396],[2398,2976],[3020,3180],[3185,3194],
    '<span class="yg-result-chip">已浏览</span>',[3197,3287],
    '          ${enabled?[1,2,3].map(n=>\'<button type="button" class="yg-btn yg-btn-primary" data-action="rate" data-level="\'+n+\'">\'+["","没想起","模糊","答对"][n]+\'</button>\').join(""):\'<button type="button" class="yg-btn yg-btn-primary" data-action="rate" data-level="1">继续浏览</button><p class="yg-rate-note">只读练习，不评分、不改排期。</p>\'}'+String.fromCharCode(96)+';',
    [3294,3394],'saveSession() {}',[3402,3551],
    'async rate(level){const session=this.session; if(!session?.cardState||this.pendingGrade)return;',
    'const state=session.cardState, current=state.words[state.active]; if(!current?.shown||current.settled)return;',
    'if(enabled){this.pendingGrade=true;try{const response=await mark("word/"+state.active,"rate:"+level);if(response.progress)this.state.progress[state.active]=response.progress}catch(e){notify(e.message);return}finally{this.pendingGrade=false}}',
    'current.checked=current.settled=true; const next=Object.keys(state.words).find(k=>state.words[k].required&&!state.words[k].settled);',
    'if(next){this.activateWord(next,{initial:false});this.render({preserveScroll:true});return}',
    'if(session.index+1>=session.cards.length)return this.pauseToToday();',
    [3606,3611],[3613,3819],
    'speak() {}',[3906,3909], 'export {YGUI,YGMemory}')
    .replace('contextAction(cmd,arg){','async contextAction(cmd,arg){')
    .replace('    action(cmd,arg){','    async action(cmd,arg){')
    .replace('if(node)node.innerHTML=this.bankItems();','if(node)safeMarkup(node,this.bankItems());')
    .replace('this.renderSettings()', 'this.renderHome()')
    .replace('const states = {};', 'const states = Object.create(null);')
    .replace('评价只记录你真实点下的档位。暂停会保留本组、当前词和已揭晓状态。','主动评价才会同步，暂停可保留本轮页面。')
    .replaceAll(/(region|this\.root)\.innerHTML = ([^\n]+);/g,'safeMarkup($1, $2);')
    .replace('题面在新标签页打开。按题号顺序填字母，不确定的位置可以填 ?。草稿只存在本地。','点题号打开原书，填好答案后点提交。')
    .replaceAll('稍后再看','下一项'))
  // The reviewed Obsidian view supplies the UI, including Today, filters,
  // review controls and the answer drawer. Storage stays in the Android bridge.
  edit('ybt-mistakes/main.js', t=>t(
    "import {notify,overlay} from '../host.js'",
    "import {enabled} from '../portal.js'",
    "import {renderMarkdown} from '../math-text.js'",
    [12,140],[144,154],[171,314],[332,341],[379,383],[409,449],[464,468],[481,508],
    [519,565],[633,790],[792,792],[805,824],
    [831,925],[1110,1117],[1131,1166],
    'export {parseNote}',
    'export class NotesStore {',[6033,6035],[6109,6139],'}',
    [6173,6462],
    'if(state.saving||!enabled)return;state.saving=true;',
    'try{await options.onGrade(state.index,score)}catch(e){notify(e.message);return}finally{state.saving=false}',
    [6463,6463],[6465,6479],[6480,6484],
    'export class NotesView { constructor(){',[6517,6525],'}',
    [6573,6613],[6616,6675],
    'main.appendChild(this.emptyState("还没有数学笔记","请核对数学笔记的同步。"));',
    [6677,6745],'main.appendChild(this.emptyState("还没有板书","板书整理后会出现在这里。"));',
    [6747,6774],'main.appendChild(this.emptyState("还没有记忆卡","请核对笔记中的记忆卡。"));',
    [6776,6807],[6809,6831],[6833,6838],[6841,6859],[6862,6883],
    'host.appendChild(this.emptyState("板书还没整理",note.boardError));',
    [6885,6889],'}',[6982,6988],'host.appendChild(this.emptyState("还没有自己的总结",""));',
    [6990,6998],'host.appendChild(this.emptyState("还没有记忆卡",""));',
    [7000,7019],[7021,7048],'}',
    'export {S,button,h,parseCard,parseMark,normalizeMath}',
    'export class CardStore {',[1006,1078],'}',
    'export class MarksStore {',[1213,1242],'}',
    'export class MistakeView { constructor(){this.plugin={settings:{...DEFAULT_SETTINGS}};',
    [2190,2244],'}',
    [2359,2361],'this.cleanupBatchUi();clearTimeout(this._librarySearchTimer);this.timerEl=null;',
    [2362,2368],[2375,2423],[2425,2434],
    'const inboxCount=this.inbox.length;',
    [2437,2476],[2481,2506],[2508,2691],[2725,2728],
    [2967,3251],[3257,3472],
    [3672,3692],[3699,3717],[3723,3743],[3749,3749],[3752,3762],[3764,3802],
    [3804,3813],'resizeDrawer.textContent="↖";',[3815,3859],
    'const pad=await this.padFor(card,main);if(main!==this.mainEl)return;',
    'if(pad?.canRate)this.addReviewGrading(card,sheet,revealWrap);',
    [3862,3876],[3878,3879],'if(pad?.bar)actions.prepend(pad.bar);',
    [3882,3882],'if(pad?.el)work.appendChild(pad.el);',[3889,3890],[3892,3892],[3894,3896],
    [3949,3961],[3963,3965],[3967,3979],
    [4171,4171],[4174,4199],[4201,4201],[4203,4791],[4795,4902],
    'await renderMarkdown(null,markdown,holder);',[4913,5098],
    [5102,5235],[5243,5247],[5289,5334],
    'const modal={contentEl:h("div","ybt-modal")};',[5337,5355],
    'renderMarkdown(null,bodyMd,body);modal.contentEl.appendChild(body);',
    [5360,5361],'modal.contentEl.closest(".sw-shade")?.remove();',[5363,5364],
    'modal.contentEl.appendChild(actions);overlay(modal.contentEl);}',
    [5464,5464],'const files=this.inbox;',[5468,5472],[5474,5477],
    'const text=file.text;',[5485,5507],'"请在电脑整理错题候选。"', [5511,5578],[5590,5590],[5592,5631],'}')
    .replaceAll('.empty()', '.replaceChildren()')
    .replaceAll('.addClass(','.classList.add(')
    .replaceAll('const saved = await this.store.appendReview(', 'await this.store.appendReview(')
    .replace('忘了、模糊、会了各点一次，记录会写回本地。','按实际回忆情况选一档。')
    .replace('先遮住结论，说出四条定值和点差法，再点开对照。','先遮住结论，回忆后再点开对照。')
    .replaceAll('new Notice(', 'notify(')
    .replaceAll('const out = {};','const out = Object.create(null);')
    .replaceAll('Object.assign({}, fm,','Object.assign(Object.create(null), fm,')
    .replace('if (!done) {','if (enabled&&!done) {')
    .replace('前两档还会问一下订正没有。','前两档可记录订正情况。')
    .replace('错题候选确认后入库；ChatGPT 标记只读展示，不进入错题本。','在电脑确认错题候选后入库。'))
}
