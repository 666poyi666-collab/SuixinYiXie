'use strict';
const {ROOT,FILE,check,day,parse,own,object}=require('./protocol');
const review=require('./review');
const line=s=>String(s||'').replace(/[\r\n\t]/g,' ').replace(/[\[\]<>!|]/g,ch=>String.fromCharCode(ch.charCodeAt(0)+65248));
const plain=s=>String(s||'').split(/\r?\n/).map(x=>'    '+x).join('\n');
const one=(xs,predicate)=>{
  const matches=xs.filter(predicate);
  check(matches.length===1,'找不到唯一的学习项目');
  return matches[0];
};
function summary(e,id) {
  const ref=e.path?'资料位置　'+line(e.path)+(e.page?' · PDF '+e.page+' 页':''):'';
  return ['# '+line(e.subject)+' · '+line(e.title),'',day(e.at)+' · '+line(e.label),ref,'',
    plain(e.text||'（无附言）'),'',e.ink?'附有独立重做笔迹 · '+e.ink.strokes.length+' 笔':'',
    '','平板提交记录　'+id,''].join('\n');
}
function frontmatter(raw,patch) {
  const part=/^(\uFEFF?---\r?\n)([\s\S]*?)(\r?\n---[ \t]*(?:\r?\n|$))/.exec(raw);
  check(part,'原卡缺少有效的头信息');
  const newline=part[1].endsWith('\r\n')?'\r\n':'\n', values=Object.create(null);
  const fields=part[2].split(/\r?\n/);
  for(const [i,s] of fields.entries()) {
    const match=/^([a-zA-Z][a-zA-Z0-9_-]*):[ \t]*(.*)$/.exec(s);
    if(!match) continue;
    const [,key,v]=match;
    check(!own(values,key),'原卡头字段重复');
    let data=v.trim();
    if(data.startsWith('"')) {
      try { data=JSON.parse(data); } catch { check(false,'原卡引号不完整'); }
    } else if(data.startsWith("'")&&data.endsWith("'")) data=data.slice(1,-1);
    values[key]=data;
    if(patch&&own(patch,key)) {
      check(!/^[>|]/.test(v),'不支持多行进度字段');
      fields[i]=key+': '+JSON.stringify(patch[key]);
    }
  }
  if(!patch) return values;
  for(const k in patch) if(!own(values,k)) fields.push(k+': '+JSON.stringify(patch[k]));
  return part[1]+fields.join(newline)+part[3]+raw.slice(part[0].length);
}
function attemptFolder(value) {
  let n=0xcbf29ce484222325n;
  for(const c of value) n=BigInt.asUintN(64,(n^BigInt(c.codePointAt(0)))*0x100000001b3n);
  return '数学/错题/ink/attempts/'+n.toString(16).padStart(16,'0');
}
function convertInk(e) {
  const seen=new Set();
  const strokes=e.ink.strokes.map(s=>{
    check(typeof s.id==='string'&&s.id&&!seen.has(s.id)&&Array.isArray(s.p)&&s.p.length>0,'笔迹编号冲突');
    seen.add(s.id);
    const width=Number.isFinite(s.w)&&s.w>0?Math.min(s.w,48):2;
    const points=s.p.map(p=>{
      check(Array.isArray(p)&&p.length>=2&&p.every(Number.isFinite)&&
        p.slice(0,2).every(n=>n>=(s.t==='shape'?-3:0)&&n<=(s.t==='shape'?4:1)),'手写采样无效');
      const point={x:p[0],y:p[1],w:width};
      if(p.length>=4) Object.assign(point,{p:Math.max(0,Math.min(1,p[2])),t:Math.max(0,p[3])});
      if(p.length>=6&&p[4]>0&&p[4]<=Math.PI/2+1e-6) {
        // Android captures tilt and clockwise orientation in radians. The history viewer reads
        // two projected angles in degrees, with the screen's y-axis pointing down.
        const tilt=Math.min(Math.PI/2,p[4]),r=Math.sin(tilt),z=Math.cos(tilt);
        point.tx=Math.atan2(r*Math.sin(p[5]),z)*180/Math.PI;
        point.ty=Math.atan2(-r*Math.cos(p[5]),z)*180/Math.PI;
      }
      return point;
    });
    const brush={w:width,zoom:Number.isFinite(s.zoom)&&s.zoom>0?s.zoom:1,pressure:s.pressure===true,penProfile:'huawei'};
    if(['ballpoint','highlighter','pencil','shape'].includes(s.t)) brush.t=s.t;
    if(s.straight===true) brush.straight=true;
    return {space:'page',tool:'pen',color:/^#[0-9a-f]{6}$/i.test(s.c)?s.c:'#221c16',width,points,brush};
  });
  const raw=JSON.stringify({version:2,cardPath:e.path,updatedAt:e.at,strokes});
  check(Buffer.byteLength(raw)<=8388608,'转换后超出错题插件的笔迹上限');
  return raw;
}
async function math(tx,e,id,score) {
  const raw=await tx.get(e.path), old=frontmatter(raw);
  check((old.status||'active')==='active'&&(old.itemKey||'')===e.params.itemKey,'原卡标识或状态已变化');
  const patch={}, date=day(e.at);
  if(score) {
    check(!old.lastReviewed||old.lastReviewed<=date,'本次练习早于已有评分');
    const seconds=Math.round(e.durationMs/1000), minutes=e.durationMs?Math.max(1,Math.round(seconds/60)):0;
    Object.assign(patch,review.math(old,score,e.at));
    if(minutes) patch.avgMinutes=old.avgMinutes?Math.round((+old.avgMinutes*(patch.reps-1)+minutes)/patch.reps*10)/10:minutes;
    if(score<=2) Object.assign(patch,{wrongStatus:'open',lastWrongAt:date});
    if(e.ink) await tx.create(attemptFolder(old.itemKey||e.path)+'/'+Date.parse(e.at)+'-'+id+'.json',convertInk(e));
    await tx.append(FILE.mathLog,{key:'study/'+id,ts:e.at,date,itemKey:old.itemKey||'',path:e.path,label:old.label||e.title,
      section:old.section||'',score,mode:old.reviewMode||'redo',minutes,seconds,stage:patch.stage,due:patch.due,
      note:e.text,errorTags:[],correction:score<=2?'open':''});
  } else if(e.action==='correct') patch.wrongStatus='corrected';
  else if(e.action==='explain') patch.lastWrongNote=e.text;
  const body=frontmatter(raw,patch), nl=body.includes('\r\n')?'\r\n':'\n';
  const heading=/^##[ \t]+我的做题记录[ \t]*\r?$/m.exec(body);
  const row='- '+date+' · '+line(e.label)+(e.text?' · '+line(e.text):'')+' <!-- study-'+id+' -->';
  check(!body.includes('<!-- study-'+id+' -->'),'该练习已存在，请核对回执');
  let next;
  if(heading) {
    const index=heading.index+heading[0].replace(/\r$/,'').length;
    next=body.slice(0,index)+nl+row+body.slice(index);
  } else next=body+nl+nl+'## 我的做题记录'+nl+row+nl;
  await tx.set(e.path,next);
}

async function shared(tx,e,id,score) {
  const state=parse(await tx.get(FILE.state)), library=parse(await tx.get(FILE.lib));
  check(Number.isInteger(state.revision)&&state.revision>=0,'生物语文版本未确认');
  const retention=state.settings?.desiredRetention??.9;
  if(e.type==='image') {
    const bio=state.biology,card=bio.cards[e.target];
    check(card?.key===e.target&&card.active&&Array.isArray(bio.events),'遮挡卡不可用');
    check(!bio.events.some(x=>x.id==='bio-'+id),'重复的生物评价');
    card.sched=review.biology(card.sched,score,e.at,retention);
    card.updatedAt=e.at;
    bio.events.push({id:'bio-'+id,subject:'biology',cardKey:e.target,rating:score,at:e.at,durationMs:e.durationMs});
  } else {
    const itemId=e.type==='zh'?e.target:e.params.itemId;
    const item=one(library.chinese.items,x=>x.id===itemId);
    const zh=state.chinese;
    if(e.type==='segment') {
      check(/^\d+-\d+$/.test(e.params.part)&&e.target===itemId+'/'+e.params.part&&typeof e.params.label==='string','分段不匹配');
      (zh.segments??=[]).push({id,at:e.at,itemId,part:e.params.part,label:e.params.label,ok:e.action==='segment:ok'});
    } else {
      const previous=zh.schedules[itemId];
      check(previous&&Array.isArray(zh.events)&&!zh.events.some(x=>x.id==='zh-'+id),'篇目排期无法确认');
      zh.schedules[itemId]=review.chinese(previous,score,e.at,retention,item,zh.events);
      zh.events.push({id:'zh-'+id,subject:'chinese',itemId,rating:score,at:e.at,firstStudy:previous.state===0,durationMs:e.durationMs});
    }
  }
  state.revision++; state.updatedAt=new Date(Math.max(Date.parse(state.updatedAt)||0,Date.parse(e.at))).toISOString();
  await tx.set(FILE.state,JSON.stringify(state));
}
async function atlas(tx,e,id,score) {
  const d=parse(await tx.get(FILE.atlas)), p=e.params, key='study/'+id;
  check(d.version===1,'生物导图版本不兼容');
  const retention=parse(await tx.get(FILE.state)||'{}').settings?.desiredRetention??.9;
  if(e.type==='redo') {
    const additional=await tx.get(FILE.coach);
    const source=[...(d.userQ||[]),...Object.values(d.revised||{}),...(additional?parse(additional).items:[])];
    check(source.some(q=>q.key===e.target)&&!d.archived.includes(e.target),'错题已归档或不存在');
    const result=e.action==='answer'?'已作答':['独立做对','需要提示','仍然答错','已订正'][+e.action.slice(-1)];
    const previous=d.redos.filter(row=>row.q===e.target).at(-1);
    check(!previous||Date.parse(previous.at)<=Date.parse(e.at),'已有更新的重做记录');
    d.redos.push({at:e.at,q:e.target,result,answer:e.text||(previous?.result==='已作答'?previous.answer:''),webId:id.slice(0,32)});
  } else {
    const task=e.type==='atlas';
    const old=task?d.cardReviews[e.target]:null;
    const prev=task?old?.sched:d.sched[e.target];
    const count=p.count;
    check(Number.isInteger(count)&&count>0,'没有可核对的遮挡');
    check(!prev||old?.pending||prev.state!==2||Date.parse(prev.due)<=Date.parse(e.at),'该卡尚未到期');
    const sched=review.biology(prev,score,e.at,retention);
    if(task) {
      const card=one(d.studyCards,x=>x.key===p.cardKey&&!x.deleted);
      check(p.child?old?.branch&&old.cardKey===card.key&&e.target===card.key+':'+old.branch:e.target===card.key,'分支归属不一致');
      d.cardReviews[e.target]={...old,cardKey:card.key,pending:false,sched};
      d.cardEvents.push({key,task:e.target,cardKey:card.key,name:p.child?old.name:card.name,child:p.child,added:[],
        misses:[],at:e.at,rating:score,count});
    } else {
      check(!d.trash.includes(e.target)&&(d.branches.some(b=>b.id===e.target)||own(d.edits,e.target)||own(d.sched,e.target)),'分支不存在');
      d.sched[e.target]=sched;
      d.events.push({id:e.target,key,at:e.at,rating:score,orig:false,count});
    }
  }
  await tx.set(FILE.atlas,JSON.stringify(d));
}

async function chemistry(tx,e,id,score) {
  const lessons=parse(await tx.get(FILE.course));
  check(lessons.format===1,'化学课程版本不兼容');
  const rows=lessons.lessons.flatMap(l=>l.rounds);
  const round=one(rows,r=>e.target===r.id||e.type==='problem'&&e.target.startsWith(r.id+'/q'));
  if(e.type==='problem'&&round.id!==e.target) {
    const index=e.target.slice(round.id.length+2);
    check(/^\d+$/.test(index)&&round.examples[+index]&&!round.examples[+index].withheld,'练习题已调整');
  }
  const entry={id:e.target,key:'chem/'+id,at:e.at,title:e.title};
  if(e.type==='problem') {
    entry.kind='problem';
    entry.result=['独立完成','提示后完成','待订正','已订正','暂缓'][+e.action.slice(-1)];
    if(e.text) entry.note=e.text;
  } else if(score) {
    entry.kind='recall'; entry.rating=score; entry.missed=[];
    check(round.branches.some(b=>/【[^【】]+】/.test(b.text)),'本轮没有可评价的回忆空');
  } else {
    const [kind,v]=e.action.split(':');
    entry.kind=kind;
    entry[{listen:'heard',mark:'star',retell:'done'}[kind]]=v==='1';
  }
  const history=(await tx.get(FILE.chem)||'').split(/\r?\n/).filter(x=>x.trim()).map(parse);
  for(const row of history) {
    check(row.key&&row.id&&Number.isFinite(Date.parse(row.at))&&typeof row.title==='string'&&
      ['listen','problem','recall','mark','retell','paper'].includes(row.kind),'化学记录不完整');
    if(row.kind==='recall') check(Number.isFinite(Date.parse(row.sched?.due))&&Array.isArray(row.missed)&&
      [1,2,3,4].includes(row.rating),'化学回忆记录无效');
  }
  const old=history.filter(x=>x.kind===entry.kind&&x.id===entry.id).at(-1);
  check(!old||Date.parse(old.at)<=Date.parse(entry.at),'已有更新的化学记录');
  if(score) {
    check(!old||Date.parse(old.sched.due)<=Date.parse(e.at),'本轮还未到期');
    const retention=parse(await tx.get(FILE.state)||'{}').settings?.desiredRetention??.9;
    entry.sched=review.schedule(old?.sched,score,e.at,retention);
  }
  await tx.append(FILE.chem,entry);
}
async function english(tx,e,id,score) {
  const p=e.params;
  if(e.type==='weekly'){
    const source=await tx.get(FILE.weekly);
    const raw=source.match(/^const YGWeekly = (\{[^\r\n]+\});\r?$/m);
    check(raw&&Number.isInteger(p.day)&&Number.isInteger(p.index)&&p.index>=0&&e.target===p.day+'/'+p.index,'预习词表不匹配');
    const item=one(parse(raw[1]).lessons,l=>l.no===p.day).items[p.index];
    check(item&&item.word===e.title&&[1,2,3].includes(score),'词项不匹配');
    const data=parse(await tx.get(FILE.progress)),engine=require('sxxy-memory');
    check(object(data.progress)&&Array.isArray(data.logs)&&engine,'需要英语记忆引擎');
    const key=engine.key(item);
    check(!data.progress[key]?.updatedAt||Date.parse(data.progress[key].updatedAt)<=Date.parse(e.at),'已有新的记忆进度');
    const applied=engine.apply(data,item,score,{day:day(e.at).replaceAll('-',''),now:e.at,mode:item.type?'phrases':'words'});
    applied.log.id=applied.log.encounterId='study:'+id;
    data.lessonMarks={...data.lessonMarks,[p.day]:{...data.lessonMarks?.[p.day],[key]:score}};
    await tx.set(FILE.progress,JSON.stringify(data));return;
  }
  if(e.type==='word') {
    const lib=parse(await tx.get(FILE.words));
    const card=one(lib.cards,c=>c.id===p.cardId);
    check((card.headwordId===p.wordId||card.members?.some(m=>m.wordId===p.wordId))&&
      lib.words[p.wordId]?.word===e.target&&lib.words[p.wordId]?.inBook===1,'词族成员不匹配');
    const current=await tx.get(FILE.progress);
    if(e.ledger===FILE.initial) await tx.get(FILE.progress,'-');
    const data=parse(current||await tx.get(FILE.initial));
    check(object(data.progress)&&Array.isArray(data.logs),'词族进度未载入');
    check(!data.logs.some(x=>x.id==='study:'+id),'重复的单词进度');
    const progress=data.progress[e.target]??={wordId:'ew:'+e.target,state:1,process:0,efactor:0,reviewDate:'20990101',
      learnedAt:null,durationDays:0,resultHistory:'',durationHistory:'',r1:0,r2:0,reFail:0,reSuccess:0,cFail:0};
    check([1,3,9].includes(progress.state)&&(!progress.updatedAt||Date.parse(progress.updatedAt)<=Date.parse(e.at)),'单词状态有更新');
    data.logs.push(review.word(progress,score,e,id));
    data.savedAt=new Date(Math.max(Date.parse(data.savedAt)||0,Date.parse(e.at))).toISOString();
    await tx.set(FILE.progress,JSON.stringify(data));
    return;
  }
  const pack=parse(await tx.get(FILE.pack)), original=await tx.get(FILE.reading);
  const state=original==null?{edition:pack.edition,day:pack.start,days:{}}:parse(original);
  check(state.edition===pack.edition&&String(pack.edition)===p.edition&&Number.isInteger(p.day)&&
        Array.isArray(pack.days[p.day-1])&&object(state.days),'阅读版本不匹配');
  const log=state.days[p.day]??={scores:{},levels:{},answers:{}};
  check(object(log.scores)&&object(log.levels)&&object(log.answers),'阅读进度无效');
  if(e.type==='paper') {
    const part=one(pack.papers[p.day].parts,row=>row[0]===p.code);
    check(e.target===p.edition+'/'+p.day+'/'+p.code&&part[4]===p.len&&/^[ABCD?]+$/.test(e.text)&&
        e.text.length===p.len&&p.code!=='__proto__','阅读答案长度或篇目不符');
    log.answers[p.code]=e.text;
  } else {
    check(e.target===p.edition+'/'+p.day+'/'+p.index&&Number.isInteger(p.index)&&Array.isArray(pack.all[p.index])&&
      (pack.days[p.day-1].includes(p.index)||pack.phraseStudy?.days?.[p.day]?.order?.includes(p.index)),
      '阅读词条不属于本日');
    if(score) log.scores[p.index]=score;
    else log.levels[p.index]=+e.action.slice(-1);
  }
  await tx.set(FILE.reading,JSON.stringify(state));
}

async function note(tx,e,id) {
  const math=e.subject==='数学', physics=e.subject==='物理', mistake=e.action==='mistake';
  const folder=math?(mistake?'数学/错题/inbox':'数学/笔记/平板记录'):physics?'物理/物理笔记/平板记录':
    ROOT+'/学习记录/'+e.subject;
  const title=line(e.title)+' · '+line(e.label);
  let contents='---\ntitle: '+JSON.stringify(title)+'\nsource: '+JSON.stringify('study/'+id)+'\n';
  if(mistake&&math) {
    contents+='itemKey: "study|'+id+'"\nlabel: '+JSON.stringify(line(e.title))+
      '\nsection: "平板待核"\nwrongStatus: open\nmature: false\nstatus: inbox\n---\n\n## 题面\n'+
      line(e.title)+'\n\n题面来源：'+line(e.path)+(e.page?' · PDF '+e.page:'')+'\n\n## 错因\n'+plain(e.text)+'\n';
  } else {
    contents+='created: '+JSON.stringify(day(e.at))+'\n---\n\n'+summary(e,id);
  }
  await tx.create(folder+'/'+day(e.at)+'-'+id+'.md',contents);
}
async function apply(tx,e,id) {
  const score=e.action.startsWith('rate:')?Number(e.action.slice(-1)):0;
  if(['note','mistake','studied'].includes(e.action)||e.type.endsWith('-pdf')) return note(tx,e,id);
  switch(e.type) {
    case 'math': return math(tx,e,id,score);
    case 'mark': return tx.set(e.path,frontmatter(await tx.get(e.path),{status:'done'}));
    case 'memory': return tx.append(FILE.memory,{key:'study/'+id,date:day(e.at),note:e.source,
      section:e.params.section,title:e.params.title,card:e.params.index,score,type:'memory',at:e.at});
    case 'zh': case 'segment': case 'image': return shared(tx,e,id,score);
    case 'atlas': case 'branch': case 'redo': return atlas(tx,e,id,score);
    case 'chem': case 'problem': return chemistry(tx,e,id,score);
    case 'reading': case 'paper': case 'word': case 'weekly': return english(tx,e,id,score);
    default: check(false,'尚不支持此操作');
  }
}
module.exports={apply,summary,attemptFolder,convertInk};
