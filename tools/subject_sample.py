"""Make an empty-directory, synthetic six-subject tablet vault for offline regression."""
import json
from pathlib import Path
import subprocess
import sys

from study_sample import BASE, DATA, WORDS, pdf


def generate(folder):
    root = Path(folder).resolve()
    if root.exists() or any(p.name.casefold() in {".obsidian", "obsidian vault"}
                            or (p / ".obsidian").exists() for p in [root, *root.parents]):
        raise ValueError("请选择全新的隔离目录，不能在个人仓库内生成样本")
    source = "import {fixtures} from './subject-web/fixtures.mjs';console.log(JSON.stringify(fixtures))"
    data = json.loads(subprocess.check_output(["node", "--input-type=module", "-e", source],
                                             cwd=Path(__file__).parent))
    root.mkdir(parents=True)

    def write(name, value):
        path = (root / name).resolve()
        if root not in path.parents or path.exists():
            raise ValueError("样本路径错误或重复")
        path.parent.mkdir(parents=True, exist_ok=True)
        if not isinstance(value, (bytes, str)):
            value = json.dumps(value, ensure_ascii=False)
        with path.open("xb") as out:
            out.write(value if isinstance(value, bytes) else value.encode("utf-8"))

    atlas = "生物语文/插件源码/atlas/"
    for subject, mapping in {
        "zh": {"library": DATA+"library.json", "state": DATA+"state.json"},
        "en": {"library": WORDS+"library.json", "progress": WORDS+"progress.json",
               "reading": WORDS+"reading-pack.json"},
        "math": {"math": BASE+"math.local.json"},
        "chem": {"chem": BASE+"jumps.local.json", "course": BASE+"course.local.json",
                 "log": DATA+"化学学习/练习记录.jsonl"},
        "bio": {"bio": BASE+"biology.local.json", "shelf": atlas+"shelf.json",
                "days": atlas+"plan.json"}
    }.items():
        for key, dest in mapping.items():
            write(dest, data[subject][key])
        for book in data[subject].get("books", []):
            write(book, pdf(subject.title()))
        for note, contents in data[subject].get("cards", []):
            write(note, contents)
    write("物理/力与运动.pdf", pdf("Physics"))
    write("物理/物理笔记/力与运动.md", "---\ntitle: 力与运动\n---\n## 讲义\n区分位移和路程。\n")
    write("语文/古诗文选读.pdf", pdf("Chinese"))


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("python -X utf8 tools/subject_sample.py <全新测试目录>")
    generate(sys.argv[1])
