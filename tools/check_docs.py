"""Check the project's Markdown links and the trace from requirements to work areas."""
from pathlib import Path
import re
import sys
from urllib.parse import unquote

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs"
SOURCES = [ROOT / x for x in ("README.md", "AGENTS.md", "变更记录.md")]
SOURCES.extend(sorted(DOCS.rglob("*.md")))
ID = re.compile(r"(?<![A-Za-z0-9_-])[A-Z]{2,10}-[0-9]{2}(?![0-9])")
LINK = re.compile(r"!?\[[^\]\n]*\]\(([^)\n]+)\)")
errors = []
pages = {}
edges = {}


def error(file, message):
    errors.append(f"{file.relative_to(ROOT)}: {message}")


for file in SOURCES:
    if not file.is_file():
        error(file, "缺少文档")
        continue
    text = file.read_text(encoding="utf-8-sig")
    pages[file] = text
    if not text.startswith("# "):
        error(file, "缺少主标题")
    edges[file] = set()
    fence = None
    for n, line in enumerate(text.splitlines(), 1):
        mark = line.lstrip()[:3]
        if mark in ("~~~", chr(96) * 3):
            if not fence:
                fence = mark
            elif fence == mark:
                fence = None
            continue
        if fence:
            continue
        for link in LINK.findall(line):
            link = unquote(link.split("#", 1)[0])
            if not link or link.startswith(("https://", "http://", "mailto:")):
                continue
            dest = (file.parent / link).resolve()
            if ROOT not in dest.parents and dest != ROOT:
                error(file, f"第 {n} 行链接超出项目 {link}")
            elif not dest.exists():
                error(file, f"第 {n} 行目标缺失 {link}")
            elif dest.suffix.lower() == ".md":
                edges[file].add(dest)
    if fence:
        error(file, "代码块未闭合")

seen = set()
pending = [ROOT / "README.md"]
while pending:
    url = pending.pop()
    if url not in seen:
        seen.add(url)
        pending.extend(edges.get(url, ()))
for file in set(pages) - seen:
    error(file, "从项目首页无法到达")

req = DOCS / "用户需求.md"
branch = DOCS / "分支" / "README.md"
ids = [m[1] for line in pages.get(req, "").splitlines()
       if (m := re.match(r"^\|\s*([A-Z]+-\d\d)\s*\|", line))]
if not ids or len(ids) != len(set(ids)):
    error(req, "缺少需求编号或编号重复")
listed = set(ID.findall(pages.get(branch, "")))
for key in sorted(set(ids) ^ listed):
    error(branch, "需求与分支索引不一致 " + key)
for file in sorted(pages):
    for key in sorted(set(ID.findall(pages[file])) - set(ids)):
        error(file, "未定义需求 " + key)
for name in ("main", "书写引擎", "性能与渲染", "平板界面", "PDF阅读", "存储与同步", "跨端显示", "MCP批改"):
    topic = DOCS / "分支" / f"{name}.md"
    if topic not in edges.get(branch, set()):
        error(branch, "未挂接专题 " + name)
subjects = DOCS / "分支" / "学科" / "README.md"
for name in ("语文", "数学", "英语", "物理", "化学", "生物"):
    topic = subjects.with_name(f"{name}.md")
    if topic not in edges.get(subjects, set()):
        error(subjects, "未挂接学科 " + name)
gradle = (ROOT / "app/build.gradle").read_text(encoding="utf8")
version = re.search(r"""versionName\s+['"]([^'"]+)['"]""", gradle)
if not version:
    error(ROOT / "app/build.gradle", "未读到版本名")
else:
    v = version[1]
    for file in (ROOT / "README.md", ROOT / "变更记录.md"):
        if v not in pages.get(file, ""):
            error(file, "缺少当前版本 " + v)
    if DOCS / "验证" / f"{v}.md" not in pages:
        error(DOCS, "缺少当前版本验证范围说明 " + v)
if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print(f"通过：{len(pages)} 份文档，{len(ids)} 条需求，六科齐全，本地链接和版本记录完整。")
