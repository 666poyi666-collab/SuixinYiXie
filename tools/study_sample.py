"""Generate a self-contained six-subject vault. Never searches for or copies a real vault."""
import argparse
import binascii
import datetime
import json
from pathlib import Path
import struct
import zlib

BASE = "生物语文/插件源码/src/chem/"
DATA = "生物语文/学习数据/"
WORDS = "英语/背单词/data/"


def pdf(label):
    objects = [b"<< /Type /Catalog /Pages 2 0 R >>",
               b"<< /Type /Pages /Count 3 /Kids [4 0 R 6 0 R 8 0 R] >>",
               b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"]
    for idx in range(3):
        stream = (f"BT /F1 22 Tf 40 772 Td (Studio 07 / {label} / page {idx + 1}) Tj ET\n"
                  "BT /F1 16 Tf 40 699 Td (01. Work independently. Show all steps.) Tj ET\n"
                  + "".join(f"0.85 G 40 {y} m 550 {y} l S\n" for y in range(130, 690, 38))).encode()
        objects.extend([(f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] "
                         f"/Resources << /Font << /F1 3 0 R >> >> /Contents {5 + idx * 2} 0 R >>").encode(),
                        f"<< /Length {len(stream)} >>\nstream\n".encode() + stream + b"endstream"])
    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, obj in enumerate(objects, 1):
        offsets.append(len(out))
        out.extend(f"{i} 0 obj\n".encode() + obj + b"\nendobj\n")
    start = len(out)
    out.extend(f"xref\n0 {len(objects)+1}\n0000000000 65535 f \n".encode())
    for offset in offsets:
        out.extend(f"{offset:010d} 00000 n \n".encode())
    out.extend(f"trailer\n<< /Size {len(objects)+1} /Root 1 0 R >>\nstartxref\n{start}\n%%EOF\n".encode())
    return bytes(out)


def diagram():
    def chunk(name, data):
        return (struct.pack(">I", len(data)) + name + data +
                struct.pack(">I", binascii.crc32(name + data)))
    pixels = bytearray()
    for y in range(240):
        pixels.append(0)
        for x in range(480):
            r = ((x-240)/190)**2 + ((y-120)/95)**2
            pixels.extend((28, 103, 112) if .93 < r < 1 else
                          (225, 95, 64) if (x-240)**2 + (y-120)**2 < 32**2 else
                          (203, 235, 230) if r < 1 else (255, 255, 255))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 480, 240, 8, 2, 0, 0, 0)) +
            chunk(b"IDAT", zlib.compress(bytes(pixels))) + chunk(b"IEND", b""))


def generate(root, day):
    root = root.expanduser().resolve()
    if any(x.casefold() in {"obsidian vault", ".obsidian"} for x in root.parts) or any(
            (x / ".obsidian").exists() for x in [root, *root.parents]):
        raise ValueError("样本不能放进已有 Obsidian 库")
    if root.exists() and (not root.is_dir() or any(root.iterdir())):
        raise ValueError("只接受全新目录或空目录")
    root.mkdir(parents=True, exist_ok=True)

    def write(name, data):
        dest = root / name
        dest.parent.mkdir(parents=True, exist_ok=True)
        if not isinstance(data, (str, bytes)):
            data = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
        with dest.open("xb") as file:
            file.write(data.encode("utf-8") if isinstance(data, str) else data)

    old = str(day - datetime.timedelta(days=2))
    future = str(day + datetime.timedelta(days=12))
    at = old + "T04:00:00.000Z"
    sched = dict(state=2, due=at, stability=3.1, difficulty=4.5, elapsedDays=2,
                 scheduledDays=3, learningSteps=0, reps=2, lapses=0, lastReviewAt=old+"T00:00:00.000Z")
    for key, label in [("数学", "Math"), ("物理", "Physics"), ("化学", "Chemistry"),
                       ("生物语文/生物题库", "Biology"), ("英语/背单词/阅读练习", "English"), ("语文", "Chinese")]:
        write(key+"/样本讲义.pdf", pdf(label))
    math = "数学/样本讲义.pdf"
    write(BASE+"math.local.json", dict(files={math: dict(name="样本", count=3)},
          rows=[dict(id="a", chapter="代数", course=1, no=1, title="方程", groups=[dict(name="例题", keys=["101"])])],
          items={"101": dict(path=math, p=2, printed="12", anchor=[.15,.21], g="样本", t="第101题",
                             topic="一元一次方程", span=True, also=["副101"]),
                 "副101": dict(path=math, p=1, g="另一版", t="第101题", topic="方程")}))
    for label, status, due in [("代数重做","active",old), ("几何回想","active",future), ("历史题","archived",old)]:
        write("数学/错题/cards/样本/"+label+".md", f"""---
itemKey: "demo|{label}"
label: "{label}"
section: "样本"
topic: 方程
status: {status}
reviewMode: {"redo" if label=="代数重做" else "recall"}
due: {due}
stage: 2
difficulty: 3
reps: 2
lapses: 1
extra: preserve
---
# {label}
## 题面
求 $2x+3=7$ 的解。写出关键步骤。
## 我的原答
没有保存
## 标准答案
$x=2$
## 解析
移项，系数化为一。
## 我的做题记录
- 历史记录应保留
""")
    write("数学/错题/inbox/候选.md", "---\nlabel: 待核对\nwrongStatus: open\n---\n## 题面\n判断负数的平方是否为正。\n## 解析\n正数。\n")
    write("数学/错题/marks/样本.md", "---\ntitle: 易忘条件\nstatus: open\nmarkKind: weak\n---\n检查分母。\n")
    write("数学/笔记/练习.md", """---
title: 代数笔记
section: 样本
status: 待背
---
## 我的总结
除法前要确认分母。
## 记忆卡
@@@ybt-cards
- 问：分母可以为零吗？
  答：不可以。
- Q: 加法单位元
  A: 零。
@@@
""".replace("@@@", chr(96)*3))
    write("物理/物理笔记/速度.md", "---\ntitle: 速度\nsummary: 匀速运动\n---\n## 讲义\n速度方向与位移方向相同。\n")
    text = "\n\n".join(f"第{k}段。" + ("晨光照进书房，案上铺开素纸。沿着河岸慢走，听见水声和鸟鸣。" * 4) for k in "一二三")
    zh = [dict(id="poem",title="晨读",author="合成样例",volume="必修上",officialIndex=1,text=text,chars=316),
          dict(id="poem2",title="晨读",author="合成短篇",volume="必修上",officialIndex=2,text="山前云散，江上舟归。",chars=8)]
    rect = dict(x=.4,y=.32,width=.2,height=.36)
    bio = dict(key="bio:l:p:b", lectureId="l",pageId="p",branchId="b",active=True,sched=sched,title="结构辨认")
    page = dict(pageId="p",lectureId="l",sourcePdfPage=1,naturalSize=dict(width=480,height=240),
                promptMediaId="cell",answerMediaId="cell",branches=[dict(id="b",title="结构辨认",
                memberIds=["h"],bounds=dict(x=0,y=0,width=1,height=1))],hotspots=[dict(id="h",regions=[rect])])
    write(DATA+"media/cell.png",diagram())
    write(DATA+"library.json",dict(schemaVersion=1,chinese=dict(items=zh),media={"cell":"media/cell.png"},
         biology=dict(lectures=[dict(id="l",title="细胞示意图",pages=[page])],initialCards={bio["key"]:bio})))
    write(DATA+"state.json",dict(schemaVersion=1,revision=7,updatedAt=at,
         settings=dict(activeChineseVolume="必修上",desiredRetention=.9,chineseMaxPerDay=3,readingOrder="review-first"),
         chinese=dict(schedules={"poem":sched,"poem2":dict(sched,state=0,reps=0,lastReviewAt=None)},events=[],plan={str(day):["poem2"]},
                      notes={"poem":{"0":"朗读时注意停顿。"}},marks={},segments=[],completedByDay={}),
         biology=dict(cards={bio["key"]:bio},events=[],confirmed={},customMedia={},notes={})))
    write(DATA+"语文安排.json",[dict(day=str(day),volume="必修上",newIds=["poem2"],reviewFirst=["poem"],order="review-first",
                                  newLimit=1,reviewBatch=5,reason="样本排期")])
    for subject, folder, rid, course in [("biology","生物语文/生物题库","b1","细胞"),("jumps","化学","c1","溶液")]:
        def target(k, n):
            return dict(path=folder+"/样本讲义.pdf",p=n,g=course,t=k,key=k,anchor=[.1,.15])
        write(BASE+subject+".local.json",dict(rows=[{"id":rid,"course":course,"topic":"基础辨析",
              "lesson":"第一讲","no":1,"learn":[target("L1",1)],"do":[target("A1",2)]}]))
    rnd = dict(id="c1",title="浓度",label="物质的量浓度",task="说出定义",advice="确认单位",
               branches=[dict(title="定义",text="物质的量除以【溶液体积】，符号【c】。",cue="写出公式")],
               problem=dict(prompt="2 mol 溶于水制成 1 L 溶液，浓度是多少？",solution="2 mol/L",target="定义"),
               examples=[dict(label="例一",pos="例一",detail="0.5 mol 配成 2 L",origin="合成",review="0.25 mol/L")],
               refs=[],segments=[])
    write(BASE+"course.local.json",dict(format=1,lessons=[dict(id="lesson",name="溶液",code="样本课",stage="基础",rounds=[rnd])]))
    write(DATA+"化学学习/练习记录.jsonl",json.dumps(dict(kind="listen",id="c1",heard=True,key="chem/sample",at=at,title="浓度"),ensure_ascii=False)+"\n")
    atlas="生物语文/插件源码/atlas/"
    write(atlas+"course.local.mjs","export const rows = [['leaf',0,'细胞膜','细胞膜具有[选择透过性]。'],];\n"
          "export const text = {leaf:'细胞膜具有[选择透过性]。'}\n\nexport const memos={};\n")
    write(atlas+"manuscript.mjs","export const labels = [\n// 合成标题\n['root','',10,10,10,'细胞结构',0],\n];\n")
    write(atlas+"questions.local.mjs","export const baseQuestions = [\n"
          "['example','合成练习','第1题','',0,0,'概念辨析','需要提示','细胞膜是否允许所有物质自由通过？','','否。'],\n"
          "].map(row=>row);\n")
    study=dict(key="unit",name="细胞的结构",map="jj36",ids=["leaf"],heads=["root"],omit=[],maskNames=[],bodies={})
    q=dict(key="example",source="合成练习",number="第1题",kind="概念辨析",prompt="细胞膜是否允许所有物质自由通过？",
           thinking="",origin="需要提示",day="1",ids=["leaf"],proposal=[],weak=[],good=False,confirmed=True)
    write(DATA+"生物学习/导图与复习.json",dict(version=1,day=1,branches=[],maps=[],edits={},trash=[],userQ=[],
          revised={},archived=[],redos=[],events=[],cardEvents=[],tasks=[],sched={},studyCards=[study],cardReviews={
          "unit":dict(cardKey="unit",pending=False,sched=sched),"unit:leaf":dict(cardKey="unit",pending=True,branch="leaf",
          name="膜的性质",ids=["leaf"],heads=[])},notes={}))
    write(DATA+"生物学习/共学索引.json",dict(schema=1,items=[q],cards=[
          dict(id="unit",title="细胞的结构",ids=["leaf"],due=at,pending=False,child=False),
          dict(id="unit:leaf",title="膜的性质",ids=["leaf"],pending=True,child=True)],
          branches=[dict(id="leaf",title="细胞膜",active=False,state=0,missed=[])],events=[],redos=[],cardEvents=[]))
    words={"w":dict(word="grow",display="grow",inBook=1),"w2":dict(word="growth",inBook=1),"w3":dict(word="grown",inBook=0)}
    write(WORDS+"library.json",dict(words=words,cards=[dict(id="family",headword="grow",headwordId="w",posFull="动词",
          chapter="样本章",phonetic="ɡrəʊ",meaning="生长",members=[dict(wordId="w2",posFull="名词",meaning="成长"),
          dict(wordId="w3",meaning="长成的")])]))
    write(WORDS+"study-plan.json",dict(new=["family"]))
    write(WORDS+"progress.json",dict(settings={},progress={"grow":dict(wordId="ew:grow",state=3,process=1,efactor=2.5,
          durationDays=3,reviewDate=old.replace("-",""),resultHistory="A",durationHistory="0",r1=0,r2=0,reFail=0,reSuccess=0,cFail=0)},logs=[]))
    write(WORDS+"reading-pack.json",dict(edition="demo",start=1,docs=["样本阅读"],days=[[0,1]],lv=[1,2],
          all=[["grow","生长","Trees grow.",0,"R1","树木生长。"],["take root","扎根","Seeds take root.",3,"R1","种子扎根。"]],
          papers={"1":dict(pdf="样本讲义.pdf",parts=[["A","短篇",1,1,3]],extra="样本讲义.pdf",more=[["解析",2]])}))
    write(WORDS+"reading-progress.json",dict(edition="demo",day=1,days={"1":dict(scores={"0":2},levels={},answers={})}))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--day", type=datetime.date.fromisoformat,
                        default=datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=8))).date())
    args = parser.parse_args()
    generate(args.output, args.day)
    print("六科隔离样本已生成。")
