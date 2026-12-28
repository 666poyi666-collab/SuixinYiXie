/**
 * Offline build. Usage: node tools/subject-web/build.mjs <empty temp dir>/subjectWebAssets
 * HANDNOTE_SUBJECT_VAULT overrides ~/Documents/Obsidian Vault. No npm, plugin entry,
 * build script or JS compiler from the Vault is run. See sources.json for reviewed input hashes.
 */
import { readFileSync, writeFileSync, readdirSync, mkdtempSync, rmSync, mkdirSync, lstatSync, realpathSync, existsSync } from 'node:fs'
import { homedir, tmpdir } from 'node:os'
import { join, dirname, resolve, relative, sep, basename } from 'node:path'
import { fileURLToPath } from 'node:url'
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { transform } from './convert.mjs'

const here = dirname(fileURLToPath(import.meta.url))
const local = file => readFileSync(join(here, file), 'utf8').replaceAll('\r\n', '\n')
const vault = realpathSync(process.env.HANDNOTE_SUBJECT_VAULT || join(homedir(), 'Documents', 'Obsidian Vault'))
const src = '生物语文/插件源码/'
const sha = bytes => createHash('sha256').update(bytes).digest('hex')
const reviewed = JSON.parse(local('sources.json'))
const output = resolve(process.argv[2] || '')
const inDir = (parent, path) => {
  const rel = relative(parent, path)
  return !!rel && !rel.startsWith('..') && !/^(?:[A-Za-z]:|[\\/])/.test(rel)
}
const appBuild = resolve(here, '../../app/build')
if (basename(output) !== 'subjectWebAssets' || process.argv.length !== 3 ||
    (!inDir(appBuild, output) && !inDir(realpathSync(tmpdir()), output)) || inDir(vault, output))
  throw Error('输出必须是应用 build 或独立临时目录下的 subjectWebAssets')
for (let p = output; p !== dirname(p); p = dirname(p))
  if (lstatSync(p,{throwIfNoEntry:false})?.isSymbolicLink()) throw Error('拒绝通过链接写入构建目录')

function input(path) {
  let file = vault
  for (const part of path.split('/')) {
    if (!part || part === '.' || part === '..' || /[\\:]/.test(part)) throw Error('非法源码路径')
    file = join(file, part)
    if (lstatSync(file).isSymbolicLink()) throw Error('拒绝链接输入 ' + path)
  }
  if (!lstatSync(file).isFile() || !inDir(vault, realpathSync(file))) throw Error('非普通文件 ' + path)
  return readFileSync(file)
}
function pinned(file) {
  if (!Object.hasOwn(reviewed, file) || /\.local\.|\.json|(?:^|\/)(?:backups|dist\/main\.js)/.test(file))
    throw Error('未授权输入 ' + file)
  const root = /^(yigou-words|ybt-mistakes)\//.test(file) ? '.obsidian/plugins/' : src
  const text = input(root + file).toString('utf8').replace(/^\uFEFF/, '').replaceAll('\r\n', '\n')
  if (sha(text) !== reviewed[file]) throw Error('插件版本变化，请重新审核转换范围 ' + file)
  return text
}
function write(dir, file, bytes) {
  const path = join(dir, file)
  if (!inDir(dir, path)) throw Error('非法输出')
  mkdirSync(dirname(path), {recursive:true})
  writeFileSync(path, bytes, {flag:'wx'})
}

// Gradle merges the entire asset root. Fail before replacing anything if it also
// contains stale, unrelated or linked files. Only the owner can remove those.
function checkOutput(dir, files, prefix = '') {
  for (const entry of readdirSync(dir)) {
    const name = prefix + entry
    const path = join(dir, entry)
    const info = lstatSync(path)
    if (info.isDirectory() && files.some(file => file.startsWith(name+'/')))
      checkOutput(path, files, name+'/')
    else if (!info.isFile() || info.nlink !== 1 || !files.includes(name))
      throw Error('输出目录含未授权文件，请核对后重试')
  }
}

const work = mkdtempSync(join(tmpdir(), 'handnote-subject-web-'))
const staging = join(work, 'src')
const assets = join(work, 'subject-web')
try {
  // Standalone npm @esbuild/win32-x64 0.28.2. Copy verified bytes into a private
  // temp dir before starting the compiler. No require(), plugin hooks or install steps.
  const exe = process.env.HANDNOTE_SUBJECT_ESBUILD
    ? readFileSync(process.env.HANDNOTE_SUBJECT_ESBUILD)
    : input(src + 'node_modules/@esbuild/win32-x64/esbuild.exe')
  if (sha(exe) !== 'c7bee37877d0aa6a046e52783fa0a2cf1a9ce5579d68bb3083bda99d4bff18ef')
    throw Error('需要已核验的 Windows x64 esbuild 0.28.2 独立编译器')
  write(work, 'esbuild.exe', exe)
  const libraries = {
    'node_modules/preact/compat/dist/compat.mjs': 'node_modules/preact/compat.js',
    'node_modules/preact/dist/preact.mjs': 'node_modules/preact/index.js',
    'node_modules/preact/hooks/dist/hooks.mjs': 'node_modules/preact/hooks.js',
    'node_modules/preact/jsx-runtime/dist/jsxRuntime.mjs': 'node_modules/preact/jsx-runtime.js',
    'node_modules/ts-fsrs/dist/index.mjs': 'node_modules/ts-fsrs/index.js'
  }
  const css = {}
  const sources = {}
  for (const file of Object.keys(reviewed)) {
    const content = pinned(file)
    if (libraries[file]) write(staging, libraries[file], content)
    else if (file.endsWith('/LICENSE')) write(assets, file.split('/')[1] + '-LICENSE.txt', content)
    else if (file.endsWith('.css')) css[file] = content
    else sources[file] = content
  }
  transform(sources)
  for (const [name, content] of Object.entries(sources)) write(staging, name, content)
  for (const name of ['host.js','portal.js','physics.jsx','zh.jsx','en.js','bio.jsx','chem.jsx','math.jsx','selectors.jsx','mistakes.js'])
    write(staging, name, local(name))
  const jump = ['src/chem/jump.css', 'src/chem/math-panel.css']
  const styles = {
    physics: [],
    zh: ['styles.css','src/ui/subjects.css'],
    en: ['yigou-words/styles.css'],
    math: ['ybt-mistakes/styles.css', ...jump],
    bio: ['atlas/studio.css','atlas/workspace.css',...jump],
    chem: ['styles.css','src/ui/subjects.css','src/chem/chem.css','src/chem/boards.css','src/chem/assessment.css',...jump]
  }
  for (const [id, sheets] of Object.entries(styles)) {
    const page = id === 'en' ? 'en.js' : id + '.jsx'
    const out = join(assets,id)
    const meta = join(work,id+'.json')
    execFileSync(join(work,'esbuild.exe'), [page, '--bundle','--platform=browser','--format=iife',
      '--target=chrome90','--jsx=automatic','--jsx-import-source=preact','--charset=utf8',
      '--legal-comments=none','--log-level=warning','--minify','--metafile='+meta,'--outfile='+join(out,'app.js')],
      {cwd:staging, windowsHide:true, stdio:'inherit', env:{...process.env,NODE_PATH:'',NODE_OPTIONS:''}})
    const inputs = Object.keys(JSON.parse(readFileSync(meta,'utf8')).inputs)
    if (inputs.some(name => name.startsWith('..') || name.includes(':') || name.endsWith('.json') || name.includes('.local.')))
      throw Error('非预期打包输入')
    const code = readFileSync(join(out,'app.js'),'utf8')
    if (/\b(?:eval|fetch|require|importScripts|Function)\s*\(|XMLHttpRequest|WebSocket|indexedDB|localStorage|sessionStorage|speechSynthesis|navigator\.clipboard|https?:\/\/(?!www\.w3\.org\/)/.test(code)
        || /window\.confirm\b|getAbstractFileByPath|\.adapter\b/.test(code))
      throw Error('构建中含未授权能力，请检查 ' + id)
    const style = sheets.map(file => css[file]).join('\n') + '\n' + local('tablet.css') + '\n' + local('portal.css')
    if (/@import|url\s*\(\s*(?!#)/i.test(style)) throw Error('拒绝外部样式资源')
    write(out,'app.css',style)
    let html = local('index.html').replace('<body>', '<body class="sw-' + id + '">')
    if (id === 'bio') html=html.replace("img-src 'none'","img-src data:")
    if (id === 'math') {
      // Reuse the existing prepareOfflineMath output. No second copy or network fallback.
      html = html.replace("img-src 'none'", "font-src 'self'; img-src 'none'")
        .replace('</head>', '<link rel="stylesheet" href="formula/dist/katex.min.css">\n</head>')
        .replace('<!--SUBJECT_DATA-->', '<script defer src="formula/dist/katex.min.js"></script>\n' +
          '<script defer src="formula/dist/contrib/auto-render.min.js"></script>\n<!--SUBJECT_DATA-->')
    }
    write(out,'index.html',html)
    console.log(id + ' · ' + inputs.length + ' modules · ' + sheets.length + ' original styles · ' + sha(code).slice(0,16))
  }
  // Publish only complete builds. Replace known outputs, never recursively delete a caller path.
  const dest = join(output, 'subject-web')
  const names = [...Object.keys(styles).flatMap(id => ['app.css','app.js','index.html'].map(f => id+'/'+f)),
                 'preact-LICENSE.txt','ts-fsrs-LICENSE.txt']
  if (existsSync(output)) checkOutput(output, names.map(name => 'subject-web/'+name))
  for (const name of names) {
    const file = join(dest,name)
    if (existsSync(dirname(file)) && lstatSync(dirname(file)).isSymbolicLink()) throw Error('非法输出链接')
    if (existsSync(file)) {
      if (!lstatSync(file).isFile() || lstatSync(file).nlink !== 1) throw Error('非法输出文件')
      if (sha(readFileSync(file)) === sha(readFileSync(join(assets,name)))) continue
      rmSync(file)
    }
    write(dest,name,readFileSync(join(assets,name)))
  }
} finally {
  if (dirname(work) === resolve(tmpdir()) && basename(work).startsWith('handnote-subject-web-'))
    rmSync(work,{recursive:true,force:true})
}
