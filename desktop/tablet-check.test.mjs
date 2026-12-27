import {test} from 'node:test';
import assert from 'node:assert/strict';
import {replyToChecks} from './tablet-check.mjs';

const id="a".repeat(24),request="2".repeat(32);
function fixture() {
  const files=new Map();
  const service={
    live:true,desktop:true,writes:0,
    path:(id,kind)=>"sync/"+id+"."+kind+".json",
    read:async file=>files.get(file),
    adapter:{
      stat:async file=>files.has(file)?{mtime:1,size:104}:null,
      write:async (file,raw)=>{files.set(file,JSON.parse(raw));service.writes++;}
    }
  };
  const check=service.path(id,"check"),reply=service.path(id,"reply");
  return {service,files,check,reply};
}
test("confirms an exact check only once across retries and restarts",async()=>{
  const {service,files,check,reply}=fixture();
  files.set(check,{schema:1,request,sentAt:1000});
  await replyToChecks(service,[check],true,1234);
  assert.deepEqual(files.get(reply),{schema:1,request,sentAt:1000,confirmedAt:1234,state:"ready"});
  await replyToChecks(service,[check],false,1500);
  delete service.handledTabletChecks;
  await replyToChecks(service,[check],false,2000);
  assert.equal(service.writes,1);
  files.set(check,{schema:1,request:"3".repeat(32),sentAt:2200});
  await replyToChecks(service,[check],false,18000);
  assert.equal(files.get(reply).state,"received");
  assert.equal(service.writes,2);
});
test("ignores unexpected paths, stale checks, corrupt data, unloaded and non-desktop hosts",async()=>{
  const {service,files,check}=fixture();
  files.set(check,{schema:1,request,sentAt:1000});
  files.set("other/"+check,files.get(check));
  await replyToChecks(service,["other/"+check],true,1500);
  await replyToChecks(service,[check],true,900000);
  service.live=false;await replyToChecks(service,[check],true,1500);
  service.live=true;service.desktop=false;await replyToChecks(service,[check],true,1500);
  service.desktop=true;files.set(check,{schema:1,request:"invalid",sentAt:1000});
  await replyToChecks(service,[check],true,1500);
  assert.equal(service.writes,0);
});
