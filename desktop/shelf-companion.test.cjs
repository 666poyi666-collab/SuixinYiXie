const test=require('node:test')
const assert=require('node:assert/strict')
const fs=require('node:fs/promises')
const os=require('node:os')
const path=require('node:path')
const vm=require('node:vm')

async function load(){
  const code=await fs.readFile(path.join(__dirname,'../plugin/shelf-companion/main.js'),'utf8')
  const module={exports:{}}
  vm.runInNewContext(code,{module,require:id=>id==='obsidian'?{Plugin:class{}}:require(id)})
  return module.exports.testing
}
test('book-specific display, explicit preference wins',async()=>{
  const {clean}=await load()
  const f={name:'01 语法填空（题目+答案，答案在最后）.pdf',path:'英语/grammar.pdf'}
  assert.equal(clean(f,new Map()),true)
  assert.equal(clean(f,new Map([[f.path,false]])),false)
  assert.equal(clean({name:'02 完形填空.pdf',path:'英语/2.pdf'},new Map()),false)
})
test('copy once, preserve original and a later destination edit',async t=>{
  const folder=await fs.mkdtemp(path.join(os.tmpdir(),'sxxy-move-'))
  t.after(()=>fs.rm(folder,{recursive:true,force:true}))
  const {pair}=await load()
  const source='old.pdf',target='new.pdf'
  const file=n=>path.join(folder,n)
  const bytes=JSON.stringify({version:3,pages:{1:[{id:'sample'}]},unknown:7})
  await fs.writeFile(file(source+'.ink.json'),bytes)
  await fs.writeFile(file(target),'PDF')
  await pair(folder,source,target)
  assert.equal(await fs.readFile(file(target+'.ink.json'),'utf8'),bytes)
  await fs.writeFile(file(target+'.ink.json'),'later')
  await assert.rejects(pair(folder,source,target))
  assert.equal(await fs.readFile(file(target+'.ink.json'),'utf8'),'later')
  assert.equal(await fs.readFile(file(source+'.ink.json'),'utf8'),bytes)
})
test('refuse an existing original PDF and invalid source data',async t=>{
  const folder=await fs.mkdtemp(path.join(os.tmpdir(),'sxxy-invalid-'))
  t.after(()=>fs.rm(folder,{recursive:true,force:true}))
  const {pair}=await load()
  const file=n=>path.join(folder,n)
  await fs.writeFile(file('a.pdf.ink.json'),'{}')
  await fs.writeFile(file('b.pdf'),'PDF')
  await assert.rejects(pair(folder,'a.pdf','b.pdf'),/格式/)
  await fs.writeFile(file('a.pdf'),'PDF')
  await assert.rejects(pair(folder,'a.pdf','b.pdf'),/原处/)
  await assert.rejects(fs.stat(file('b.pdf.ink.json')))
})
