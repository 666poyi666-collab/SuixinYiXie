'use strict';
const fs=require('node:fs/promises');
const {watch}=require('node:fs');
const path=require('node:path');
const {Plugin,Modal,Notice,PluginSettingTab,Setting}=require('obsidian');
const {ROOT,FILE,safeName,check}=require('./protocol');
const {inspect,run}=require('./receiver');
const {AutoReceiver}=require('./auto-receive');
const {DeviceReports}=require('./devices');

class DesktopIO {
  constructor(app,active=()=>true) {
    this.app=app;
    this.active=active;
    this.adapter=app.vault.adapter;
    this.base=this.adapter.getBasePath();
  }
  async location(rel,make=false,active=()=>true) {
    check(safeName(rel),'目录名称无效');
    const parts=rel.split('/');
    let here=this.base;
    for(let i=0;i<parts.length;i++) {
      here=path.join(here,parts[i]);
      let info;
      try { info=await fs.lstat(here); }
      catch(error) {
        if(error.code!=='ENOENT') throw error;
        if(!make||i===parts.length-1) return path.join(this.base,rel);
        check(this.active()&&active());
        await this.adapter.mkdir(parts.slice(0,i+1).join('/'));
        info=await fs.lstat(here);
      }
      check(!info.isSymbolicLink()&&(i===parts.length-1||info.isDirectory()),'目录含链接或重名文件');
    }
    return here;
  }
  async read(rel) {
    const abs=await this.location(rel);
    try {
      const stat=await fs.stat(abs);
      check(stat.isFile()&&stat.size<=48*1024*1024,'文件过大或不是普通文件');
      return new TextDecoder('utf-8',{fatal:true,ignoreBOM:true}).decode(await fs.readFile(abs));
    } catch(error) { if(error.code==='ENOENT') return null; throw error; }
  }
  async list(rel) {
    try { return await fs.readdir(await this.location(rel)); }
    catch(error) { if(error.code==='ENOENT') return []; throw error; }
  }
  async stamp(rel) {
    try {
      const info=await fs.lstat(await this.location(rel),{bigint:true});
      check(info.isFile()&&info.size<=12582912n,'收件文件异常');
      return [info.size,info.mtimeNs,info.ctimeNs,info.ino].join('/');
    } catch(error) { if(error.code==='ENOENT') return null; throw error; }
  }
  async watch(dirs,notify) {
    // Watch the nearest existing parent when a new vault has no inbox yet.
    // Each observer is non-recursive. Other subjects never trigger a scan.
    const observers=[],parents=new Map();
    let open=true;
    const close=()=>{open=false; for(const w of observers) w.close();};
    try {
      for(const dir of dirs) {
        let rel='';
        for(const part of dir.split('/')) {
          if(!parents.has(rel)) parents.set(rel,new Set());
          parents.get(rel).add(part);
          const child=rel?rel+'/'+part:part;
          try { check((await fs.lstat(await this.location(child))).isDirectory()); }
          catch(error) { if(error.code==='ENOENT') break; throw error; }
          rel=child;
        }
        if(rel===dir) parents.set(dir,null);
      }
      for(const [rel,children] of parents) {
        const folder=rel?await this.location(rel):this.base;
        const w=watch(folder,{persistent:false},(event,name)=>{
          if(!open) return;
          if(!name) notify();
          else if(!children) notify(rel+'/'+name);
          else if(event==='rename'&&children.has(name)) notify();
        });
        w.on('error',()=>{if(open) notify();});
        observers.push(w);
      }
      return close;
    } catch(error) { close(); throw error; }
  }
  async put(rel,raw,active=()=>true) {
    const abs=await this.location(rel,true,active);
    check(this.active()&&active());
    try { await fs.writeFile(abs,raw,{flag:'wx',encoding:'utf8',flush:true}); }
    catch(error) { if(error.code!=='EEXIST') throw error; }
    check(await this.read(rel)===raw,'新增文件回读失败或已有不同内容');
  }
  async replace(rel,previous,next) {
    await this.location(rel);
    check(typeof this.adapter.process==='function','当前桌面端不支持版本保护');
    check(this.active());
    await this.adapter.process(rel,current=>{
      check(this.active());
      check(current===previous,'文件在导入前发生变化');
      return next;
    });
  }
  key(){ return 'yigou-jj36-v1:'+this.app.vault.getName(); }
  plugin(id){ return this.app.plugins?.getPlugin?.(id)??this.app.plugins?.plugins?.[id]; }
  async ready(rel,previous,next) {
    if(rel.startsWith(ROOT+'/')) return;
    // A dirty editor could write its old snapshot back after our compare-and-set.
    const open=this.app.workspace.getLeavesOfType('markdown').some(leaf=>leaf.view.file?.path===rel);
    check(!open,'请先关闭正在编辑的资料');
    const classes=rel.startsWith('数学/')?['ybt-mistakes','ybt-notes']:
      rel.startsWith('英语/')?['yigou-words-view','yigou-words']:['yigou-bio-chinese-view'];
    for(const cls of classes) check(!this.app.workspace.getLeavesOfType(cls).length,'请先关闭对应的学科学习面板');
    if(rel===FILE.atlas) {
      const live=localStorage.getItem(this.key());
      check(live===null||live===previous||live===next,'生物学习台缓存与文件不一致');
    }
    if(rel===FILE.state) {
      const store=this.plugin('yigou-bio-chinese')?.store;
      if(store) check(!store.saveTimer&&!store.saving&&typeof store.load==='function'&&
        (!store.savedState||[previous,next].some(s=>s&&JSON.stringify(JSON.parse(s))===store.savedState)),
        '生物语文仍有未保存进度');
    }
    if(rel===FILE.progress||rel===FILE.reading) {
      const words=this.plugin('yigou-words');
      if(words) {
        await words.progressChain; await words.readingChain;
        if(rel===FILE.reading&&words.readingCache?.state)
          check([previous,next].some(s=>s&&JSON.stringify(JSON.parse(s))===JSON.stringify(words.readingCache.state)),
            '阅读缓存与文件不一致');
      }
    }
  }
  async finish(rel,previous,next) {
    check(this.active());
    if(rel===FILE.atlas) {
      const key=this.key(), live=localStorage.getItem(key);
      check(live===null||live===previous||live===next,'生物缓存已改变，已保留原版');
      localStorage.setItem(key,next);
      check(localStorage.getItem(key)===next,'生物缓存未能回读');
    }
    if(rel===FILE.state) {
      const store=this.plugin('yigou-bio-chinese')?.store;
      if(store) await store.load();
    }
    if(rel===FILE.reading) {
      const plugin=this.plugin('yigou-words');
      if(plugin) plugin.readingCache=null;
    }
  }
}

class Confirm extends Modal {
  constructor(app,items,mode,onConfirm,onDismiss) {
    super(app); this.items=items; this.mode=mode; this.onConfirm=onConfirm; this.onDismiss=onDismiss;
  }
  onOpen() {
    const apply=this.mode==='apply';
    this.titleEl.setText(apply?'确认导入学科记录':'确认接收平板记录');
    this.contentEl.createEl('p',{text:apply?
      '请逐项核对并勾选，先选同一卡片的前序。确认后更新排期、流水或独立笔记并保留原版。请先关闭相关学科面板，暂停其他设备编辑。':
      '生成可阅读的收件副本和回执。正式排期、题卡、笔记保持原状。'});
    const list=this.contentEl.createDiv();
    list.style.maxHeight='45vh'; list.style.overflow='auto';
    const selections=[];
    for(const task of this.items) {
      const row=list.createEl('label'); row.style.display='block';
      const input=row.createEl('input',{type:'checkbox'});
      input.disabled=!!task.blocked;
      input.checked=!apply&&!input.disabled&&task.status!=='conflict';
      const {subject,title,label,at,text,path,page}=task.event;
      row.createSpan({text:' '+subject+' · '+title+' · '+label+' · '+new Date(at).toLocaleString('zh-CN')});
      if(path) row.createEl('div',{text:path+(page?' · PDF '+page+' 页':'')});
      if(task.strokes) row.createEl('div',{text:'附有独立重做笔迹 · '+task.strokes+' 笔'});
      if(text) row.createEl('p',{text});
      if(task.blocked||task.status==='conflict') row.createEl('small',{text:'请核对前序、两端版本及回执后重试'});
      selections.push({input,id:task.id});
    }
    const button=this.contentEl.createEl('button',{text:apply?'确认导入所选项':'接收所选项',cls:'mod-cta'});
    button.onclick=()=>{
      const ids=new Set(selections.filter(x=>x.input.checked).map(x=>x.id));
      if(!ids.size) return;
      button.disabled=true;
      void this.onConfirm(ids); this.close();
    };
  }
  onClose(){ this.contentEl.empty(); this.onDismiss(); }
}
class Settings extends PluginSettingTab {
  constructor(app,plugin) { super(app,plugin); this.owner=plugin; }
  display() {
    this.containerEl.empty();
    new Setting(this.containerEl)
      .setName('三端同步状态')
      .setDesc('从电脑本机 Syncthing 读取队列，只向当前讲义库写入核对时间、数量和最近提交的到达情况。')
      .addToggle(t=>t.setValue(this.owner.reporting).onChange(async value=>{
        try { await this.owner.setReports(value); }
        catch {t.setValue(this.owner.reporting);new Notice('未能保存设备状态设置');}
      }));
    new Setting(this.containerEl)
      .setName('自动接收平板学习记录')
      .setDesc('只写收件副本和签收回执。同步异常时暂停。关闭后仍可手动接收，正式导入始终需要确认。')
      .addToggle(t=>t.setValue(this.owner.enabled).onChange(async value=>{
        try { await this.owner.setAuto(value); }
        catch {
          t.setValue(this.owner.enabled);
          if(this.owner.live) new Notice('自动收件设置保存失败，请检查权限。');
        }
      }));
  }
}
module.exports=class StudyInbox extends Plugin {
  async onload() {
    this.live=true; this.layout=false; this.enabled=false; this.busy=false;
    this.io=new DesktopIO(this.app,()=>this.live);
    let config;
    try { config=await this.loadData(); }
    catch { config={autoReceive:false}; }
    if(!this.live) return;
    this.enabled=config==null||config.autoReceive===true;
    this.reporting=config?.deviceReports===true;
    for(const [mode,name] of [['receive','接收平板学习记录'],['apply','核对并导入已收记录']])
      this.addCommand({id:mode,name,callback:()=>this.preview(mode)});
    this.addSettingTab(new Settings(this.app,this));
    this.app.workspace.onLayoutReady(()=>{
      if(!this.live) return;
      this.layout=true; this.restart(); this.restartReports();
    });
  }
  restart() {
    this.auto?.stop(); this.auto=null;
    if(!this.live||!this.enabled||!this.layout) return;
    this.auto=new AutoReceiver(this.io,work=>this.exclusive(work));
    this.auto.start();
  }
  restartReports(){
    this.reports?.stop();this.reports=null;
    if(!this.layout||!this.live||!this.reporting)return;
    this.reports=new DeviceReports(this.io);this.reports.start();
  }
  async setReports(value){
    if(!this.live)return;
    const old=this.reporting;
    this.reporting=value===true;
    try{await this.persistOptions();}
    catch(error){this.reporting=old;throw error;}
    this.restartReports();
  }
  persistOptions(){
    this.saving=(this.saving||Promise.resolve()).catch(()=>{}).then(()=>{
      if(this.live)return this.saveData({autoReceive:this.enabled,...(this.reporting?{deviceReports:true}:{})});
    });
    return this.saving;
  }
  async setAuto(value) {
    if(!this.live) return;
    this.enabled=value===true;
    this.restart();
    try { await this.persistOptions(); }
    catch(error) { this.enabled=false; this.restart(); throw error; }
  }
  onunload() {
    this.live=false;
    this.reports?.stop();this.reports=null;
    this.auto?.stop(); this.auto=null;
    this.modal?.close(); this.modal=null;
  }
  async exclusive(work) {
    if(!this.live||this.busy||this.modal) return false;
    this.busy=true;
    try { await work(); return true; }
    finally { this.busy=false; }
  }
  async preview(mode) {
    const acquired=await this.exclusive(async()=>{
      try {
        const scan=await inspect(this.io);
        if(!this.live) return;
        const tasks=scan.ordered.filter(t=>mode==='receive'?(!t.received&&t.status!=='applied'):
          t.received&&['received','conflict'].includes(t.status));
        if(scan.invalid) new Notice('有 '+scan.invalid+' 份文件待核对，请检查同步完整性。');
        if(!tasks.length) { new Notice(mode==='apply'?'暂无已收待导入记录':'暂无新的平板提交'); return; }
        const modal=new Confirm(this.app,tasks,mode,ids=>{
          if(this.modal!==modal||!this.live) return;
          this.modal=null;
          return this.confirm(mode,ids);
        },()=>{ if(this.modal===modal) this.modal=null; });
        this.modal=modal; modal.open();
      } catch {
        this.modal=null;
        if(this.live) new Notice('收件目录不可用，请检查本地库和同步状态。');
      }
    });
    if(!acquired&&this.live) new Notice('收件正在处理，请稍后再试。');
  }
  async confirm(mode,approved) {
    await this.exclusive(async()=>{
        try {
          const r=await run(this.io,mode,approved);
          if(this.live) new Notice('本次接收 '+r.received+' · 导入 '+r.applied+' · 冲突 '+r.conflicts+' · 异常 '+(r.invalid+r.errors)+
            (r.conflicts||r.errors?'。请保留原件，关闭学科面板后核对版本。':''),10000);
        } catch { if(this.live) new Notice('收件未完成。请保留提交和备份，核对权限与同步状态。'); }
        finally { this.auto?.notify(); }
    });
  }
};

// Exposed for isolated filesystem tests of the exact bundled adapter.
module.exports.DesktopIO=DesktopIO;
module.exports.runInbox=run;
