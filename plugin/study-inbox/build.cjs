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
esbuild.buildSync({
  absWorkingDir: __dirname,
  entryPoints: ['main.js'], bundle:true, platform:'node', external:['obsidian'],
  format:'cjs', target:'node18', minify:true, legalComments:'inline',
  alias:{'ts-fsrs':fsrs}, outfile:path.join(dir,'main.js'),
  banner:{js:'/*! ts-fsrs 5.4.1\n'+fs.readFileSync(path.join(pkg,'LICENSE'),'utf8')+'\n*/'},
});
fs.copyFileSync(path.join(__dirname,'manifest.json'),path.join(dir,'manifest.json'));
