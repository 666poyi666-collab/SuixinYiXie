'use strict';
const {fsrs,createEmptyCard}=require('ts-fsrs');
const {days,day,midnight,check}=require('./protocol');
const clamp=(x,a,b)=>Math.min(b,Math.max(a,x));
function schedule(previous,score,at,retention=.9) {
  const now=new Date(at);
  check(!previous||Number.isFinite(Date.parse(previous.due))&&Number.isInteger(previous.state)&&
    previous.state>=0&&previous.state<=3&&(!previous.lastReviewAt||Date.parse(previous.lastReviewAt)<=+now),'排期无效或晚于本次操作');
  const input=previous?{
    state:previous.state, due:new Date(previous.due), stability:previous.stability||0,
    difficulty:previous.difficulty||0, elapsed_days:previous.elapsedDays||0,
    scheduled_days:previous.scheduledDays||0, learning_steps:previous.learningSteps||0,
    reps:previous.reps||0, lapses:previous.lapses||0,
    last_review:previous.lastReviewAt?new Date(previous.lastReviewAt):undefined
  }:createEmptyCard(now);
  const engine=fsrs({request_retention:clamp(retention,.6,.99),learning_steps:['10m'],relearning_steps:['10m'],enable_fuzz:true});
  const c=engine.next(input,now,score).card;
  return {state:c.state,due:c.due.toISOString(),stability:c.stability,difficulty:c.difficulty,
    elapsedDays:c.elapsed_days,scheduledDays:c.scheduled_days,learningSteps:c.learning_steps,
    reps:c.reps,lapses:c.lapses,lastReviewAt:c.last_review?.toISOString()||null};
}
function chinese(previous,score,at,retention,item,events) {
  const next=schedule(previous,score,at,retention);
  if(next.state!==2) next.due=midnight(at);
  else {
    const history=events.filter(e=>e.itemId===item.id).sort((a,b)=>Date.parse(a.at)-Date.parse(b.at));
    const today=history.filter(e=>day(e.at)===day(at));
    const learning=previous.state<=1||today.some(e=>e.firstStudy);
    const right=today.filter(e=>e.rating>=3).length+Number(score>=3);
    const chars=item.chars;
    let span=(Date.parse(next.due)-Date.parse(at))/days*(chars>=800?.5:chars>=400?.7:chars>=150?.85:1);
    if(score===2) {
      let n=1;
      for(let i=history.length-1;i>=0&&history[i].rating<=2;i--) n++;
      span=Math.min(span,7)*(.8**Math.min(3,n));
    }
    if(learning&&score>=3&&right<2) next.due=midnight(at);
    else if(span>0) next.due=midnight(at,Math.ceil(span));
  }
  return next;
}
function biology(previous,score,at,retention) {
  const next=schedule(previous,score,at,retention), tomorrow=midnight(at,1);
  if(next.state!==2) next.due=new Date(at).toISOString();
  else if(!previous||previous.state<=1) next.due=tomorrow;
  else next.due=new Date(Math.max(Date.parse(tomorrow),Date.parse(midnight(next.due)))).toISOString();
  return next;
}
function math(old,score,at) {
  const stage=clamp(Math.round(+old.stage||0)+[0,-2,-1,1,2][score],0,11);
  const difficulty=clamp((+old.difficulty||3)+[0,.3,.15,-.05,-.15][score],1,5);
  const factor=(1+(3-difficulty)*.13)*(old.reviewMode==='recall'?.85:1);
  const span=Math.max(1,Math.round([1,2,4,7,12,18,26,36,50,70,95,125][stage]*factor));
  return {stage,difficulty:Math.round(difficulty*10)/10,lapses:(+old.lapses||0)+(score<3?1:0),
    reps:(+old.reps||0)+1,due:day(at,span),lastReviewed:day(at),lastScore:score};
}
function streak(text) {
  let good=0,bad=0;
  for(const ch of text.toUpperCase()) {
    if(ch==='X') { good=0; bad++; }
    else if(ch==='C') { if(good&&good>=bad) bad++; else good=bad=0; }
    else if(/[0-9ABDEF]/.test(ch)) { good++; bad=0; }
    else good=bad=0;
  }
  return good>=bad?good:-bad;
}
function word(p,level,e,id) {
  const {at,target,params}=e;
  const today=day(Date.parse(at)-4*3600000);
  const before=p.r2===3?3:p.reSuccess||0, first=!p.r1;
  const wasNew=p.state===1&&!['r1','r2','reFail','reSuccess','cFail'].some(k=>p[k]);
  let r1=p.r1||level,fail=p.reFail||0,pass=p.reSuccess||0,cFail=first?0:p.cFail||0;
  let r2=cFail&&level===3?2:level;
  if(level===1) { fail++; cFail++; if(cFail>=3&&before!==2) pass++; }
  if(r2===2) pass++;
  const mode=r2===3?3:pass,done=mode===3;
  const rating=!done?0:r1===3?1:r1===2&&r2===3&&fail===0?2:r1===2&&r2===3&&fail===1?3:
    r1===1&&r2===3&&fail===1?4:(r1===1&&r2!==3)||fail>=3?5:6;
  if(done) {
    const old=p.durationDays||0, hist=p.resultHistory||'', tail=hist.slice(hist.lastIndexOf('#')+1);
    const reps=streak(tail),prev=streak(tail.slice(0,-1));
    const date=String(p.reviewDate||'20990101');
    const gap=date==='20990101'?0:Math.round((Date.parse(today)-Date.parse(date.replace(/^(\d{4})(\d\d)(\d\d)$/,'$1-$2-$3')))/days);
    check(Number.isFinite(gap),'单词日期无效');
    let interval=old, process=(p.process||0)+1;
    let ef=(p.state===1||!p.efactor?2.5:p.efactor)+[0,.15,0,-.25,-.5,-.75,-.75][rating];
    if(ef>.01&&ef<1.3) ef=1.3;
    if(rating<3) {
      interval+=Math.floor(Math.max(gap,0)/(rating===1?2:4));
      if(reps===2&&process===1) interval=Math.max(Math.round(ef*interval),rating===1?12:6);
      else if(reps<2&&interval<3) interval=rating===1?6:5;
      else interval=Math.round(interval*(rating===1?ef:1.2));
    } else if(rating===3) interval=Math.max(1,prev)*3;
    else { interval=rating===4&&ef>=1.7?2:1; process=1; }
    interval=Math.max(1,interval);
    const graduated=rating===1&&old+gap>=55;
    if(graduated) interval=Math.max(interval,91);
    else if(interval>90) interval=rating<=2?Math.trunc((old+90)/2):old;
    Object.assign(p,{state:graduated?9:3,process,efactor:Math.round(ef*100)/100,durationDays:interval,
      reviewDate:day(today,interval).replace(/-/g,''),resultHistory:hist+'ABCDEF'[rating-1],
      durationHistory:[p.durationHistory,old+(gap>0?'+'+gap:'')].filter(Boolean).join(',')});
    p.learnedAt||=at;
  }
  Object.assign(p,{r1:done?0:r1,r2:done?0:r2,reFail:done?0:fail,reSuccess:done?0:pass,
    cFail:before===mode?cFail:0,source:'local',updatedAt:at});
  return {id:'study:'+id,word:target,cardId:params.cardId,reviewedAt:at,direction:before===2?'zh2en':'en2zh',
    stage:mode<=1?'recognize':'produce',correct:+(level===3),wrong:+(level===1),rating,testMode:mode,
    answerLevel:level,wasNew,sessionId:null,studyBucket:null,isCardCompletion:false,encounterId:null,
    askedMode:before===2?'spell':before===1?'choice':'oral',finished:done,reviewDate:p.reviewDate,intervalDays:p.durationDays||0};
}
module.exports={schedule,chinese,biology,math,word};
