// Synthetic fixtures only. No Vault, account, recordings or device required.
const now = new Date()
const today = [now.getFullYear(),...([now.getMonth()+1,now.getDate()].map(v=>String(v).padStart(2,'0')))].join('-')
const mp = '数学/示例.pdf', bp = '生物语文/人教版教材/示例.pdf', cp = '化学/示例.pdf'
const page = path => ({path,p:3,printed:'7',g:'样例册',t:'第11题',topic:'示例主题',anchor:[.25,.5]})
const jump = (id,path) => ({id,course:'示例课',stage:'A',lesson:'示例',topic:'检索测试'+id,
  blocks:'学习块',no:1,day:1,learn:[page(path)],do:[page(path),{t:'文字题',g:'样例册',text:'纯文本示例'}]})
const round = n => ({id:'x0-'+n,title:'示例轮次'+n,label:'标记',plan:'学习',advice:'建议',task:'示例任务',summary:'小结',
  branches:[{title:'分支',text:'复习【示例】内容',cue:'提示'}],
  problem:{prompt:'合成练习',solution:'合成解析',target:'测试'},examples:[],
  refs:[{file:'demo',page:2,label:'样例资料',role:'讲义'}],
  segments:[{name:'课程分段',start:10,stop:30,transcript:'',part:'段落',blocks:['示例']}]})
const passage = n => ({id:'s'+n,title:'测试篇目'+n,text:'示例一。\n示例二。',paragraphs:['示例一。','示例二。'],
  volume:'必修上',author:'测试',tags:[],officialIndex:n,chars:8,pinyin:null})
const word = (name,i) => ({id:'card'+i,headwordId:'ew:'+name,headword:name,kind:'single',meaning:'词义'+i,
  pos:'n.',members:i?[]:[{wordId:'ew:samples',pos:'n.',meaning:'复数示例',position:1}],highlightHtml:'<b>'+name+'</b><img src="invalid" onerror="window.injected=true">'})
const words=['sample','example']
export const fixtures = {
  zh: {library:{chinese:{items:[passage(1),passage(2)]}},state:{chinese:{schedules:{s1:{state:0,due:'2026-01-01T00:00:00Z',stability:0,difficulty:0,elapsedDays:0,scheduledDays:0,learningSteps:0,reps:0,lapses:0,lastReviewAt:null}},events:[],plan:{[today]:["s1","s2"]}},settings:{activeChineseVolume:'必修上'}}},
  en: {books:['英语/背单词/阅读练习/示例.pdf'],library:{cards:words.map(word),
    words:Object.fromEntries([...words,'samples'].map(w=>['ew:'+w,{word:w,inBook:1,id:'ew:'+w}]))},
    progress:{progress:{},logs:[],settings:{testAllMembers:true}},reading:{edition:'demo',start:1,days:[[0,1]],docs:['测试册'],
      all:words.map(w=>[w,'示例释义','测试句',0,'示例来源','翻译']),lv:[1,2],
      papers:{1:{pdf:'示例.pdf',extra:'示例.pdf',parts:[['A','测试阅读',3,1,2]],more:[['其他',4]]}}}},
  bio: {books:[bp],bio:{names:{A:'测试'},rows:[jump('bio-1-1',bp),jump('bio-2-1',bp)]},
    days:['第 1 天　初次｜20 分钟\n- 示例安排','第 2 天　再次\n- 第二天示例'],
    shelf:{shelf:{TX1:{title:'示例教材',filename:'示例.pdf',pages:[[['检索词',0,0,10,12]],[],[]]}},sources:{}}},
  math: {books:[mp],math:{files:{[mp]:{name:'示例',count:6}},items:{'11':{...page(mp),span:true}},
    rows:[{id:'1',no:1,chapter:'示例章',course:1,title:'示例学习块',time:'',groups:[{name:'讲义',keys:['11']}]}]},
    notes:[['数学/笔记/fixture.md','---\ntitle: 示例笔记\nsection: 第1节\n---\n## 板书\n```ybt-board\n{"title":"示例板书"}\n```\n## 记忆卡\n```ybt-cards\n- 问：示例问题\n  答：示例解答\n```\n']],
    cards:[['数学/错题/cards/样本/fixture.md','---\ntitle: 示例错题\nlabel: 示例错题\ndue: 2026-01-01\nsection: 单元甲\ntopic: 主题甲\nstatus: active\n---\n# 示例错题\n\n## 题面\n测试题面 $x^2$\n\n## 解析\n测试解析\n']]},
  chem: {books:[cp],chem:{names:{A:'测试'},rows:[jump('x0-1',cp),jump('x0-2',cp)]},
    course:{format:1,lessons:[{id:'x0',code:'示例课',name:'测试化学',group:'示例',stage:'桥接',kind:'同步',
      prerequisite:'无',scope:'范围',notes:'',rounds:[round(1),round(2)]}],
      pages:{demo:{asset:'d',name:'示例册',bytes:0,offsets:[0,1,2,3,4],vault:cp,vaultOffset:1}},texts:{},assets:[],tools:[]},log:''}
}
