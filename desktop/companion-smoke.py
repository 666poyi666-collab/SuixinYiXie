"""Isolated PDF.js integration. The browser has no route to a vault or network."""
from pathlib import Path
import os
from playwright.sync_api import sync_playwright
import pymupdf as fitz

ROOT = Path(__file__).resolve().parents[1]
plugin = ROOT / "plugin/shelf-companion"
js = ROOT / "plugin/obsidian-ai-bridge/node_modules/pdfjs-dist/build"
pdf=fitz.open()
page=pdf.new_page(width=500,height=600)
page.insert_text((20,42),"Study / PDF layer")
a=page.add_rect_annot(fitz.Rect(50,100,450,300))
a.set_colors(stroke=(1,0,0),fill=(1,0,0))
a.update()
a=page.add_stamp_annot(fitz.Rect(50,360,400,490))
a.update()
data=pdf.tobytes()
pdf.close()

def serve(route):
    address=route.request.url
    name=address.rsplit('/',1)[-1]
    if not address.startswith('http://shelf.test/'):
        return route.abort()
    if name in ['pdf.mjs','pdf.worker.mjs']:
        return route.fulfill(path=js/name,content_type='text/javascript')
    if name=='sample.pdf':
        return route.fulfill(body=data,content_type='application/pdf')
    if name=='':
        return route.fulfill(body="""<style>body{margin:0}.canvasWrapper{position:relative;width:500px;height:600px}</style>
        <div class="pdfViewer"><div class="page" data-page-number="1"><div class="canvasWrapper"><canvas width="500" height="600"></canvas></div>
        <div class="annotationLayer"><section class="stampAnnotation">Stamp</section><section class="linkAnnotation">Link</section></div>
        <canvas id="ink"></canvas></div></div>""",content_type='text/html')
    route.abort()

with sync_playwright() as pw:
    browser=pw.chromium.launch(headless=True, executable_path=os.getenv("SUBJECT_CHROMIUM"))
    window=browser.new_page()
    window.route('**/*',serve)
    window.goto('http://shelf.test/')
    window.add_style_tag(content=(plugin/'styles.css').read_text(encoding="utf8"))
    script=(plugin/'main.js').read_text(encoding="utf8")
    window.add_script_tag(content="""const module={exports:{}}, require=()=>({Plugin:class {}});\n"""+script)
    result=window.evaluate("""async()=>{
      const lib=await import('/pdf.mjs')
      lib.GlobalWorkerOptions.workerSrc='/pdf.worker.mjs'
      const loading=lib.getDocument({url:'http://shelf.test/sample.pdf'})
      const doc=await loading.promise
      const pdfPage=await doc.getPage(1)
      const viewport=pdfPage.getViewport({scale:1})
      const canvas=document.querySelector('canvas')
      const ink=document.querySelector('#ink')
      const ctx=ink.getContext('2d')
      ctx.fillStyle='blue';ctx.fillRect(25,15,12,12)
      const saved=ink.toDataURL()
      await pdfPage.render({canvas,viewport,annotationMode:1}).promise
      const raw=canvas.toDataURL()
      const page={canvas,viewport,pdfPage,renderingState:3}
      const view={containerEl:document.body,file:{path:'english.pdf'},viewer:{child:{pdfViewer:{pdfViewer:{getPageView:()=>page}}}}}
      const states=new Map(), api=module.exports.testing
      const paper=()=>document.querySelector('.sxxy-clean-paper')
      const red=c=>c.getContext('2d').getImageData(150,165,1,1).data[1] < 40
      const visible=selector=>getComputedStyle(document.querySelector(selector)).visibility==='visible'
      for(let i=0;i<3;i++){
        api.renderView(view,states,new Set(),()=>{throw Error('renderer not available')})
        await [...states.values()][0].task.promise
        if(!paper()||red(paper())||!red(canvas)||!visible('.linkAnnotation')||visible('.stampAnnotation'))
          throw Error('unexpected clean layer')
        api.dispose([...states.values()][0]);states.clear()
        if(paper()||!red(canvas)||!visible('.stampAnnotation'))throw Error('restore failed')
      }
      if(saved!==ink.toDataURL()||raw!==canvas.toDataURL()) throw Error('original canvas changed')
      await loading.destroy()
      return '3 toggles, PDF.js '+lib.version+', paper/ink/link preserved'
    }""")
    print(result)
    browser.close()
