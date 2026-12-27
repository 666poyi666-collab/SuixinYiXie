"""Local, read-only renderReviewPage adapter test. Uses isolated tablet sidecars; no online MCP call."""
from pathlib import Path
import base64, json, os, struct, subprocess, sys
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parents[1] / 'build/ink-parity'
fixtures = Path(os.environ['HANDNOTE_TEST_DIR'])
vault = Path(os.environ['HANDNOTE_PDF_ROOT'])
inputs = [
    ('math', '数学/2000题/一数解题大师2000题（2027·基础中档）/03_整册合订本/整册_题目册_2027解题大师2000题（基础中档）.pdf', 258),
    ('chem', '化学/28届第十一节物质的量浓度-课后作业.pdf', 1)]
if '257' in json.loads((fixtures/'math-tablet.json').read_bytes())['pages']:
    inputs.insert(0, ('math',inputs[0][1],257))
if (fixtures/'sx-tablet.json').exists():
    inputs.extend([('sx', '数学/数心/数心第四册必刷题.pdf', n) for n in (5,6)])

with sync_playwright() as pw:
    browser = pw.chromium.launch(headless=True, executable_path=os.getenv("HANDNOTE_TEST_BROWSER"))
    screen = browser.new_page()
    screen.route('**/*', lambda r: r.abort())
    screen.evaluate('''() => {
        window.module={exports:{}};
        window.require=(s)=>{if(s==='obsidian')return {Platform:{isDesktopApp:true}}; throw Error(s)};
    }''')
    # The Python helper below supplies the native PNG. Only replace its Node subprocess transport.
    code=(root/'review.cjs').read_text(encoding='utf8')
    assert code.count('function renderNativeBackdrop(')==1
    code=code.replace('function renderNativeBackdrop(', 'function renderNativeBackdrop(){ return window.nativeResult; } function unusedNativeTransport(')
    screen.add_script_tag(content=code)
    for tag, path, n in inputs:
        data = json.loads((fixtures/(tag+'-tablet.json')).read_bytes())
        strokes = data['pages'][str(n)]
        args = dict(file=str(vault/path),page=n,width=1200,saved={k:list(v.get('strokes',{})) for k,v in data.get('saved',{}).items()})
        raw = subprocess.check_output([sys.executable, '-I', str(root/'plugin/review_render.py')],input=json.dumps(args).encode())
        size=struct.unpack('>I', raw[:4])[0]
        info=json.loads(raw[4:4+size])
        rgb=base64.b64encode(raw[4+size:]).decode()
        result=screen.evaluate('''async ({path,n,doc,png,info})=>{
            const file={path,extension:"pdf"}, opts={path,page:n,width:1200,format:'png'};
            const bytes=Uint8Array.from(atob(png),c=>c.charCodeAt(0));
            window.nativeResult={...info,bytes};
            const plugin={app:{vault:{adapter:{exists:async()=>false,stat:async()=>null},getAbstractFileByPath:()=>file}},loadDoc:async()=>doc};
            const review=window.module.exports.renderReviewPage;
            const closed=await review(plugin,opts);
            const canvas=document.createElement("canvas");
            canvas.width=info.width;canvas.height=info.height;
            const bg=await createImageBitmap(new Blob([bytes],{type:'image/png'}));
            canvas.getContext('2d').drawImage(bg,0,0); bg.close();
            const pdfDocument={numPages:info.pageCount};
            Object.assign(plugin,{file,loadedPath:path,doc,nativeDocument:pdfDocument,nativePdf:()=>({
              pdfDocument,pdfViewer:{currentPageNumber:n,getPageView:()=>({canvas,renderingState:3})}
            })});
            const open=await review(plugin,opts);
            const old=doc.pages[n].pop();
            const without=await review(plugin,opts);
            doc.pages[n].push(old);
            return [closed.source,open.source,closed.strokeCount,open.overlayStrokeCount,closed.base64===open.base64,
                    without.base64!==open.base64];
        }''',dict(path=path,n=n,doc=dict(pages={str(n):strokes},reviewRevision=data['reviewRevision']),png=rgb,info=info))
        print(tag,n,result)
        assert result==['pdf-ink-native-review','pdf-ink-view',len(strokes),len(strokes),True,True]
    browser.close()
