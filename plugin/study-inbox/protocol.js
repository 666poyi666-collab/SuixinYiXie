'use strict';
const {createHash}=require('node:crypto');
const ROOT='随心一写/学习收件', OUT=ROOT+'/提交', ACK=ROOT+'/回执';
const B='生物语文/插件源码/src/chem/', D='生物语文/学习数据/', W='英语/背单词/data/';
const ATLAS='生物语文/插件源码/atlas/';
const FILE={
  rows:ATLAS+'course.local.mjs',labels:ATLAS+'manuscript.mjs',questions:ATLAS+'questions.local.mjs',
  math:B+'math.local.json', jumps:B+'jumps.local.json', biology:B+'biology.local.json',
  course:B+'course.local.json', chem:D+'化学学习/练习记录.jsonl',
  lib:D+'library.json', state:D+'state.json', atlas:D+'生物学习/导图与复习.json', coach:D+'生物学习/共学索引.json',
  weekly:'.obsidian/plugins/yigou-words/main.js',words:W+'library.json', progress:W+'progress.json', initial:W+'initial-state.json',
  pack:W+'reading-pack.json', reading:W+'reading-progress.json',
  mathLog:'数学/错题/.data/reviews.jsonl', memory:'数学/笔记/.data/note-reviews.jsonl'
};
class Conflict extends Error {}
function check(condition,message='学习资料版本不一致') { if(!condition) throw new Conflict(message); }
const hash=raw=>raw==null?'-':createHash('sha256').update(raw,'utf8').digest('hex');
const digest=s=>typeof s==='string'&&/^[0-9a-f]{64}$/.test(s);
const safeName=s=>typeof s==='string'&&s.length>0&&s.length<=1024&&!/[\\:#?\x00-\x1f]/.test(s)&&
  s.split('/').every(k=>k&&k.trim()===k&&!k.endsWith('.')&&!/^(?:nul|con|aux|prn|com\d|lpt\d)(?:\.|$)/i.test(k));
const plain=s=>typeof s==='string' && s.trim().length>0 && !/[\x00-\x1f]/.test(s);
const own=(o,k)=>Object.prototype.hasOwnProperty.call(o,k);
const object=o=>o!==null&&typeof o==='object'&&!Array.isArray(o);
const sourceNote=p=>safeName(p)&&/^(?:数学\/(?:错题|笔记)|物理\/物理笔记)\/[^/].+\.md$/.test(p)&&!p.includes('/.');
const days=86400000, zone=8*3600000;
const day=(stamp,offset=0)=>new Date(+new Date(stamp)+zone+offset*days).toISOString().slice(0,10);
const midnight=(stamp,offset=0)=>new Date(day(stamp,offset)+'T00:00:00+08:00').toISOString();
function parse(raw) {
  let value;
  try { value=JSON.parse(raw.replace(/^\uFEFF/,'')); } catch { throw new Conflict('记录格式错误'); }
  check(object(value),'记录格式错误');
  return value;
}
const scores='rate:[1-4]', three='rate:[1-3]', result='result:[0-3]';
function validate(raw,id) {
  check(digest(id)&&hash(raw)===id&&Buffer.byteLength(raw)<=12*1024*1024,'提交文件校验失败');
  const e=parse(raw);
  check(e.schema===1 && object(e.params) && plain(e.type) && plain(e.target) && e.target.length<=2048 &&
    !['__proto__','prototype','constructor'].includes(e.target) && plain(e.title) &&
    (e.previous===''||digest(e.previous)) && digest(e.intent) && plain(e.label) && plain(e.action) &&
    typeof e.text==='string' && e.text.length<=8000 && !e.text.includes('\0') &&
    Number.isSafeInteger(e.durationMs) && e.durationMs>=0 && e.durationMs<=days &&
    typeof e.at==='string' && /^\d{4}-\d\d-\d\dT.+Z$/.test(e.at)&&Number.isFinite(Date.parse(e.at)) &&
    Number.isSafeInteger(e.page)&&e.page>=0 && (e.path===''||safeName(e.path)) &&
    (digest(e.version)||e.version==='-')&&(digest(e.base)||e.base==='-'),'提交字段无效');
  const table={
    math:['数学',e.path,'',scores+'|correct|explain'],
    inbox:['数学',e.path,'',''],mark:['数学',e.path,'','mark-done'],
    memory:['数学',e.source,FILE.memory,three],
    note:[e.path.startsWith('物理/')?'物理':'数学',e.path,'','studied'],
    zh:['语文',FILE.lib,FILE.state,scores],segment:['语文',FILE.lib,FILE.state,'segment:(?:ok|again)'],
    atlas:['生物',FILE.atlas,FILE.atlas,scores],branch:['生物',FILE.atlas,FILE.atlas,scores],
    image:['生物',FILE.lib,FILE.state,scores],
    redo:['生物',[FILE.atlas,FILE.coach],FILE.atlas,result+'|answer'],
    chem:['化学',FILE.course,FILE.chem,scores+'|(?:listen|retell|mark):[01]'],
    problem:['化学',FILE.course,FILE.chem,'result:[0-4]'],
    weekly:['英语',FILE.weekly,FILE.progress,three],
    word:['英语',FILE.words,[FILE.progress,FILE.initial],three],family:['英语',FILE.words,'',''],
    reading:['英语',FILE.pack,FILE.reading,three+'|level:[012]'],paper:['英语',FILE.pack,FILE.reading,'paper'],
    'math-pdf':['数学',FILE.math,'',result+'|mistake|studied'],
    'chem-pdf':['化学',FILE.jumps,'',result+'|mistake|studied'],
    'bio-pdf':['生物',FILE.biology,'',result+'|mistake|studied'],
    document:[e.subject,'','','studied|mistake']
  };
  check(own(table,e.type)&&['语文','数学','英语','物理','化学','生物'].includes(e.subject),'未知学科或记录类型');
  const [subject,source,ledger,allowed]=table[e.type];
  check(e.subject===subject&&[source].flat().includes(e.source)&&[ledger].flat().includes(e.ledger)&&
      (!e.source?e.version==='-':digest(e.version))&&(!e.ledger?e.base==='-':true)&&
      (e.action==='note'||new RegExp('^(?:'+allowed+')$').test(e.action)),'记录类型与操作不匹配');
  if(['math','note','mark','inbox'].includes(e.type))
    check(sourceNote(e.path)&&e.path===e.target,'笔记目标不符');
  if(e.type==='math') check(e.path.startsWith('数学/错题/cards/'));
  if(e.type==='mark') check(e.path.startsWith('数学/错题/marks/'));
  if(e.type==='inbox') check(e.path.startsWith('数学/错题/inbox/'));
  if(e.type==='memory') check(sourceNote(e.source)&&e.source.startsWith('数学/笔记/')&&
      Number.isSafeInteger(e.params.index)&&e.params.index>=0&&e.target===e.source+'/'+e.params.index);
  if(e.type==='document') check(e.target===e.path && /\.pdf$/i.test(e.path));
  if(['note','mistake','explain','answer','paper'].includes(e.action)) check(e.text.trim(),'需要填写内容');
  if(e.params.refs!==undefined) {
    const allowed=e.type==='redo'?[FILE.questions,FILE.coach]:e.type==='atlas'?[FILE.rows,FILE.labels]:
      e.type==='branch'?[FILE.rows]:[];
    check(object(e.params.refs)&&Object.entries(e.params.refs).every(([p,v])=>allowed.includes(p)&&digest(v)),
      '来源版本无效');
  }
  if(e.ink!==undefined) {
    check(e.type==='math'&&e.action.startsWith('rate:')&&
      e.ink?.version===3&&Array.isArray(e.ink.strokes)&&e.ink.strokes.length>0,'手写版本不匹配');
    const ids=new Set();
    for(const s of e.ink.strokes) {
      check(object(s)&&plain(s.id)&&!ids.has(s.id)&&Array.isArray(s.p)&&s.p.length,'笔迹不完整');
      ids.add(s.id);
      const min=s.t==='shape'?-3:0,max=s.t==='shape'?4:1;
      for(const p of s.p) check(Array.isArray(p)&&p.length>=2&&p.every(Number.isFinite)&&
        p[0]>=min&&p[0]<=max&&p[1]>=min&&p[1]<=max,'手写采样无效');
    }
  }
  return e;
}
module.exports={ROOT,OUT,ACK,FILE,Conflict,check,hash,digest,own,object,day,midnight,days,safeName,parse,validate};
