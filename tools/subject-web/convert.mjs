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
    // Only presentation preferences (book, theme, annotations) may change in memory.
    'mutate(change) { const settings = {...this.state.settings}; change({settings});',
    '  this.state = {...this.state, settings}; this.emit() }',
    '}'))
  ui('zh-recite', t => t([1,58],[60,71],[74,83],[85,91],[137,157],[159,162],[165,165],
    [173,188],[190,201])
    .replace('onToggleMark={readOnly ? undefined : toggleMark} interactive={!readOnly}', 'interactive={false}')
    .replace('window.speechSynthesis?.cancel();','')
    .replace('{readOnly && <div class="zh-backtrack">','{articleShown && <div class="zh-backtrack">')
    .replaceAll('朗读与标注','原文辅助')
    .replace('本轮完成','本轮浏览结束').replace('只来自你的真实选择','未记录学习结果')
    .replace('各篇已按你的评价更新，下次复习时间见下方。','本轮只读，未评分或更新复习日期。')
    .replace('本轮已完成','本轮看完').replace('completedCount} /','allUnique.length} /')
    .replaceAll('朗读与工具','原文辅助')
    .replace('const completedCount = allUnique.filter((id) => completed.has(id)).length;', 'const completedCount = Math.min(index+1,allUnique.length);')
    .replace('<span>本轮完成</span>','<span>当前篇</span>')
    .replace('<span>还在本轮</span>','<span>后续篇目</span>')
    .replace('本轮顺序已固定，新的安排从下一轮生效。','本轮只读，不更新复习日期。')
    .replace('readOnly ? index+1 : completedCount','index+1'))
  ui('zh-passage', t => t([1,26],[37,59],
    '<button class="wb-secondary-btn" onClick={()=>move(idx)}>这段再练</button>',
    '<button class="wb-primary-btn" onClick={()=>idx+1===parts.length?finish():move(idx+1)}>下一段</button>',
    [62,63],[65,66]))
  ui('zh-today', t => t([1]).replace('安排新篇','查看排期')
    .replace('仅今天 · {scopeLabel}','仅本次浏览 · {scopeLabel}'))
  ui('zh-home', t => t([1,57],[64,76],[81,86],[88])
    .replace(/<button type="button" class=\{.wb-check .*?<\/button>/,'')
    .replace(/<button class="wb-icon-btn is-small" disabled=\{activeVolume===ALL\}.*?<\/button>/,'')
    .replace('切换分册可编辑','切换分册可查看')
    .replace('勾选未学篇目，安排到${dayLabel}。已学篇目可直接预览。','可预览本册篇目。排期请在原生学科中心处理。')
    .replace('勾选新篇，或使用「补至」自动挑选。','当天没有已安排的新篇。'))
  // PDF cards. No desktop PDF viewer, custom protocols, synthetic clicks or crop overlays.
  chem('math-panel.tsx', t => t([2,2],[4,4],"import {read as input, memory} from '../../host.js'","const raw = input('math')",[6])
    .replaceAll('localStorage','memory')
    .replace('open(q,q)','open(q)')
    .replace(/^\s*\{target\?\.clip&&<button.*$/m, '')
    .replace('open(r,r)','open(r)')
    .replace(/,masked\?\.clip\?root=>questionOnly\(root,masked,shelf\):undefined/,''))
  chem('math-model.ts',t=>t([1,81]))
  chem('jump-model.ts', t=>t([1]).replace("return r.course+' · 第'+r.no+'轮'", "return r.no?r.course+' · 第'+r.no+'轮':r.course"))
  chem('jump.tsx', t => t([3,3],[5,5],[7,7],
    "import {Pager,usePages} from './pager.tsx'",
    "import {clock} from './model.ts'",host,
    "let segments = new Map(); try { segments=new Map(read('course',null)?.lessons.flatMap(l=>l.rounds.map(r=>[r.id,r.segments||[]]))) } catch {}",
    [15,25],
    "function preview(app,t){ showText(t.t,t.text || '当前资料没有可用的题面或原书定位。') }",
    [50,54],"const isBio=state.subject==='bio';",[59,190],'</header>',[201,215],
    '{!shown.length&&<p class="cq-muted">本轮没有这一类题卡，可切换讲义或做题。</p>}',[216,247])
    .replace('function Selector({', 'export function Selector({book,')
    .replace('>第{h.no}轮</button>', ">{h.no?'第'+h.no+'轮':h.topic}</button>")
    .replace('const p=mode||phase;', "const p=mode||(ch[phase].length?phase:phase==='do'?'learn':'do');")
    .replace("book.names[r.stage]+' · '+r.lesson", "[book.names[r.stage],r.lesson].filter(Boolean).join(' · ')")
    .replace('{r.stage} · {book.names[r.stage]}', "{[r.stage,book.names[r.stage]].filter(Boolean).join(' · ')}")
    .replace('{h.stage}　{book.names[h.stage]}', "{[h.stage,book.names[h.stage]].filter(Boolean).join('　')}")
    .replace('entry(r.id).round.segments', '(segments.get(r.id)||[])'))
  // The pager module does not evaluate the math shelf when opening biology or chemistry.
  const math = s['src/chem/math-panel.tsx']
  const pagerStart = math.indexOf('export type PageInfo')
  const pagerEnd = math.indexOf('const shortBook=')
  if (pagerStart < 0 || pagerEnd <= pagerStart) throw Error('Pager source changed')
  s['src/chem/pager.tsx'] = "import {useRef,useState} from 'preact/hooks'\n" +
    math.slice(pagerStart,math.indexOf('  useEffect(()=>{',pagerStart))
      .replace(/function actualPage[\s\S]*?export function usePages/, 'function actualPage(){return undefined}\nexport function usePages') +
    "  return {page,sync,latest}\n}\nexport function Pager(){return null}\n"
  // The desktop selector cannot poll a live PDF here. Retain only local selection state.
  s['src/chem/math-panel.tsx'] = math.slice(0,pagerStart) +
      "import {Pager,usePages} from './pager.tsx'\nfunction actualPage(){return undefined}\n" + math.slice(pagerEnd)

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
  chem('boards.tsx', t => t([1,193],'</div>',[195,203],'<div><b>复述讲义</b>{told&&<span>已复述</span>}</div>',
    [205,295],[297])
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
  // Keep the original reveal, retry, draft and solution flows. Exclude the
  // desktop-only embedded exercises, answer keys, self-grading and log mutations.
  chem('view.tsx', t => t("import {memory as preferences} from '../../host.js'",[1,90],[96,109],
    [113,123],[125,134],[144,145],[148,148],[159,159],[161,169],[172,181],
    [187,196],[199,200],[202,204],[210,210],[212,214],[218,218],[220,220],[225,225],
    [229,360],
    ' const save:Save=async()=>{tell("只读查看，请在原生学科中心记录。");return false};',
    [374,449],[454]).replaceAll('localStorage','preferences')
    .replace('核对后评价本轮','已全部揭开')
    .replace('按 1–4 评价后安排复习。','只读自测，不会修改排期。')
    .replace('!memory.finished&&!early?', '')
    .replace('</div>:mine?', '{mine?')
    .replace('inline?.hint||q.skill', 'q.skill')
    .replace('course.pages[q.src.file]', 'course.pages?.[q.src.file]')
    .replace('round.branches[0].cue', 'round.branches[0]?.cue')
    .replace('</div>:<><h3>核对思路</h3>{inline?<p>{inline.answer}</p>:mine?', '<h3>核对思路</h3>{mine?')
    .replace('本题未单列答案页。</p>}</>}</>}', '本题未单列答案页。</p>}</>}')
    .replace(' retention={store.state.settings.desiredRetention}', '')
    .replace('fly(false);choose(n)', 'fly(false)')
    .replace(/ <button class="cx-link" onClick=\{\(\)=>void reloadChemistry[^\n]*?<\/button>/,'')
    .replace("||'x0-2'", "||rounds.find(r=>r.id==='x0-2')?.id||rounds[0].id"))
  // Reuse the plugin's parser for the read-only log, with no journal, write or reload path.
  s['src/chem/records.ts'] = [
    host, "import {combine,parseLog} from './model.ts'",
    "let log=combine([]), issue='';",
    "try {const text = read('log',null); if(text===null)issue='未同步学习记录，仅浏览课程。'; else log=parseLog(text)}",
    "catch {issue='学习记录读取失败，仅浏览课程。'}",
    "const snapshot={log,issue,loaded:true};",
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

  // The installed words file concatenates YGEngine, YGReading, YGUI, then the
  // Obsidian entry. Keep the first three. Replace persistence, audio and grading.
  edit('yigou-words/main.js', t => t("import {safeMarkup} from '../host.js'",
    [4,1003],[1008,1156],'persist() {}',[1160,1228],
    'if(!["show","skip","reset"].includes(op)) return;', [1236,1236],
    'else {',[1247,1255],[1263,1269],[1270,1507],
    'save() {return Promise.resolve()}', [1521,1523],[1525,1555],[1590,1832],[1834,2478],[2522,2682],[2687,2696],
    '<span class="yg-result-chip">已浏览</span>',[2699,2789],
    '<button type="button" class="yg-btn yg-btn-primary" data-action="rate" data-level="1">继续浏览</button>',
    '<p class="yg-rate-note">只读练习，不评分、不改排期。</p>' + String.fromCharCode(96) + ';',
    [2796,2896],'saveSession() {}',[2904,3053],
    'rate(){const session=this.session; if(!session?.cardState)return;',
    'const state=session.cardState, current=state.words[state.active]; if(!current?.shown)return;',
    'current.checked=current.settled=true; const next=Object.keys(state.words).find(k=>state.words[k].required&&!state.words[k].settled);',
    'if(next){this.activateWord(next,{initial:false});this.render({preserveScroll:true});return}',
    'if(session.index+1>=session.cards.length)return this.pauseToToday();',
    [3108,3113],[3115,3316],
    'speak() {}',[3352,3355], 'export {YGUI}')
    .replace('const states = {};', 'const states = Object.create(null);')
    .replace('评价只记录你真实点下的档位。暂停会保留本组、当前词和已揭晓状态。','本组只读练习，退出后不保留浏览位置。')
    .replace('想出来后只点你真实的档位。','点开核对后继续浏览。')
    .replace('词族仍按词形分别评价。','可逐个词形浏览。')
    .replace('<kbd>1</kbd><kbd>2</kbd><kbd>3</kbd> 评价','<kbd>1</kbd> 继续浏览')
    .replaceAll(/(region|this\.root)\.innerHTML = ([^\n]+);/g,'safeMarkup($1, $2);')
    .replace('题面在新标签页打开。按题号顺序填字母，不确定的位置可以填 ?。草稿只存在本地。','点题号后可用原生阅读器打开。此处只读查看已同步的草稿。')
    .replaceAll('稍后再看','下一项'))
  // Lift the original parser, filtered list, sorting, badges and detail header.
  // The card body is rendered with textContent. No ink, vault, mutation or plugin classes.
  edit('ybt-mistakes/main.js', t => t("import {showCard} from '../mistakes.js'",
    [12,140],[171,207],[272,299],[332,341],[379,383],[409,449],[464,468],[481,503],
    [519,536],[633,790],[792,792],[805,824], 'class CardStore {',[1006,1018],'}',
    'export class MistakeView { constructor(rows){',
    'this.store = new CardStore(); this.store.cards=rows.map(([path,text])=>parseCard(text,{path,basename:path.split("/").pop().slice(0,-3)}));',
    'this.library={q:"",section:"",topic:"",status:"",sort:"urgency"};',
    '}',
    [2646,2671],[4600,4649],[4653,4655],[4657,4731],[4932,4938],[4940,4982],
    'box.appendChild(this.emptyState("没有可浏览的错题","请核对数学错题目录并重新扫描。"));',
    [4987,5022],[5039,5095],[5098,5098],[5306,5334],
    'const modal={contentEl:h("div","ybt-modal")};',[5337,5355],
    'showCard(modal.contentEl,body,bodyMd,card);','}','}')
    .replaceAll('.empty()', '.replaceChildren()')
    .replaceAll(/this\.(exitLibrarySelectMode|syncLibrarySelectModeUI)\(\);/g,'')
    .replaceAll(/if \(this\.librarySelectMode\) this\.toggleLibrarySelection\(card\.path, row\);\s*else /g,'')
    .replaceAll('const out = {};','const out = Object.create(null);')
    .replace('Object.assign({}, fm,','Object.assign(Object.create(null), fm,'))
}
