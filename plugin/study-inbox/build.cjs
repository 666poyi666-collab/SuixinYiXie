'use strict';
const fs = require('node:fs');
const path = require('node:path');
const esbuild = require('esbuild');
const dir = path.join(__dirname, 'dist');
const fsrs = require.resolve('ts-fsrs');
const pkg = path.resolve(path.dirname(fsrs), '..');
if (JSON.parse(fs.readFileSync(path.join(pkg, 'package.json'), 'utf8')).version !== '5.4.1')
  throw Error('请安装与学科插件一致的 ts-fsrs 5.4.1');
fs.mkdirSync(dir, {recursive:true});
// Bundle the two pure scheduling modules only. The weekly assignments and vocabulary
// stay in the user's own installation and are never part of the release.
const memoryFile=path.join(require('node:os').homedir(),'Documents','Obsidian Vault','.obsidian/plugins/yigou-words/main.js');
const memory=fs.existsSync(memoryFile)?fs.readFileSync(memoryFile,'utf8').replace(/^\uFEFF/,'').replaceAll('\r\n','\n'):'';
const expected='e98ddc47c6aa8337c18716a2426f67305643adc92e33dc1618af210393f8c475';
const external={};
if(memory){
  if(require('node:crypto').createHash('sha256').update(memory).digest('hex')!==expected)throw Error('需要重新审核英语记忆引擎版本');
  const lines=memory.split('\n');
  const pure=[...lines.slice(3,1012),...lines.slice(1019,1112),'module.exports=YGMemory;'].join('\n');
  if(pure.includes('const YGWeekly')||/\brequire\s*\(|\beval\s*\(/.test(pure))throw Error('记忆引擎范围不符');
  external.stdin={contents:pure,sourcefile:'memory-runtime.js'};
  const result=esbuild.buildSync({stdin:external.stdin,platform:'node',format:'cjs',write:false,target:'node18'});
  fs.writeFileSync(path.join(dir,'memory.cjs'),result.outputFiles[0].contents);
}
esbuild.buildSync({
  absWorkingDir: __dirname,
  entryPoints: ['main.js'], bundle:true, platform:'node', external:['obsidian'],
  format:'cjs', target:'node18', minify:true, legalComments:'inline',
  alias:{'ts-fsrs':fsrs,...(memory?{'sxxy-memory':path.join(dir,'memory.cjs')}:{'sxxy-memory':path.join(__dirname,'memory-runtime.js')})}, outfile:path.join(dir,'main.js'),
  banner:{js:'/*! ts-fsrs 5.4.1\n'+fs.readFileSync(path.join(pkg,'LICENSE'),'utf8')+'\n*/'},
});
if(memory)fs.unlinkSync(path.join(dir,'memory.cjs'));
fs.copyFileSync(path.join(__dirname,'manifest.json'),path.join(dir,'manifest.json'));
