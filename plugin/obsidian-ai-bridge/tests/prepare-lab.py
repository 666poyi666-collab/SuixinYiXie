"""Build a disposable Obsidian profile with synthetic writable PDFs and optional read-only copy inputs."""
from pathlib import Path
import argparse
import json
import secrets
import shutil
import time
import pymupdf

def emit(file, data):
    file.parent.mkdir(exist_ok=True, parents=True)
    file.write_text(json.dumps(data, ensure_ascii=False), encoding='utf8')

def prepare(root, maths, exercises, app, large):
    plugin = Path(__file__).resolve().parents[1]
    ink = plugin.parents[1] / 'build/ink-parity/plugin'
    root = root.resolve()
    root.mkdir(exist_ok=False, parents=True)
    profile, vault = root/'obsidian', root/'ReviewLab'
    plugins = vault/'.obsidian/plugins'
    books = vault/'books'
    books.mkdir(parents=True)
    for source, name in [(plugin/'dist','obsidian-ai-bridge'), (ink,'pdf-ink')]:
        assert not (source/'data.json').exists()
        shutil.copytree(source,plugins/name)
    emit(plugins/'obsidian-ai-bridge/data.json',dict(port=37000+secrets.randbelow(2000),
        token=secrets.token_hex(24),autoStart=True,tunnelEnabled=False,maxImageWidth=1600))
    emit(plugins/'review-lab/manifest.json',dict(id='review-lab',name='Review Lab',author='local',
        description='Isolated saved and live snapshot checks',minAppVersion='1.8.0',version='1.0.0',isDesktopOnly=True))
    shutil.copyfile(Path(__file__).with_name('fixture-plugin.cjs'),plugins/'review-lab/main.js')
    (vault/'.obsidian/synthetic-review-only').write_text('synthetic-only-v3',encoding='utf8')
    emit(vault/'.obsidian/app.json',{})
    emit(vault/'.obsidian/core-plugins.json',[])
    emit(vault/'.obsidian/community-plugins.json',['pdf-ink','obsidian-ai-bridge','review-lab'])
    emit(profile/'obsidian.json',{'vaults':{secrets.token_hex(8):dict(ts=int(time.time()*1000),open=True,path=str(vault))}})
    if app:
        shutil.copyfile(app,profile/app.name)
    with pymupdf.open() as doc:
        for n in [1,2,3]:
            page = doc.new_page(width=600,height=800)
            page.insert_text((25,46),'Synthetic test '+str(n))
        doc.save(books/'lab.pdf')
    for name in ['lab.pdf','pending.pdf','broken.pdf']:
        shutil.copyfile(books/'lab.pdf',vault/name)
    stroke = dict(id="first",t="pen",p=[[.14,.15,.45,0],[.22,.17,.65,13],[.38,.21,.7,30]],
                  engine=2,input=2,pressure=True,penProfile="android",c="#111111",zoom=1,w=3)
    emit(books/'lab.pdf.ink.json',dict(version=3,pages={'1':[stroke],'2':[dict(stroke,id='other')]},saved={}))
    emit(vault/'pending.pdf.ink.json',dict(version=3,pages={},transaction={'writing':True}))
    (vault/'broken.pdf.ink.json').write_text('{"version":3,"pages":{',encoding='utf8')
    if large:
        shutil.copyfile(books/'lab.pdf',vault/'large.pdf')
        shutil.copyfile(large,vault/'large.pdf.ink.json')
        data=json.loads(large.read_bytes())
        emit(vault/'.obsidian/large-expected.json',dict(size=large.stat().st_size,count=len(data['pages'].get('1',[]))))
    for src, name in [(maths,'maths'),(exercises,'exercises')]:
        if src:
            for suffix in ['', '.ink.json']:
                shutil.copyfile(Path(str(src)+suffix),books/(name+'.pdf'+suffix))

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('root',type=Path)
    for k in ['maths','exercises','app','large']:
        parser.add_argument('--'+k,type=Path)
    prepare(**vars(parser.parse_args()))
