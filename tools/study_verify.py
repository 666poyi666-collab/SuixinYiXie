"""Run pure Java tests, Java -> packaged Obsidian receiver -> Java; only synthetic files."""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile

REPO = Path(__file__).resolve().parents[1]
PLUGIN = REPO / "plugin/study-inbox"
PACKAGE = "local.poyi.handnote"
SRC = REPO / "app/src/main/java/local/poyi/handnote"
TEST = REPO / "app/src/test/java/local/poyi/handnote"


def run(*args, env=None):
    subprocess.run([str(a) for a in args], cwd=REPO, env=env, check=True)


def classpath(args):
    jars = []
    for module, name in [("com.google.code.gson/gson/2.11.0", "gson-2.11.0.jar"),
                         ("junit/junit/4.13.2", "junit-4.13.2.jar"),
                         ("org.hamcrest/hamcrest-core/1.3", "hamcrest-core-1.3.jar"),
                         ("org.json/json/20240303", "json-20240303.jar")]:
        matches = list((args.jars / module).rglob(name))
        if not matches:
            raise FileNotFoundError(f"缺少 {name}，请指定包含本地依赖的 --jars 目录")
        jars.append(matches[0])
    if not args.android_jar.is_file():
        raise FileNotFoundError("请用 --android-jar 指定 android.jar")
    return os.pathsep.join(map(str, [*jars, args.android_jar]))


def main():
    home = Path.home()
    sdk = Path(os.environ.get("ANDROID_HOME", home / "AppData/Local/Android/Sdk"))
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--jars", type=Path, default=home / ".gradle/caches/modules-2/files-2.1")
    ap.add_argument("--android-jar", type=Path, default=sdk / "platforms/android-36/android.jar")
    ap.add_argument("--atlas-source", type=Path, help="可选。只读检查导图插件的三个静态源码字面量，不加载模块")
    args = ap.parse_args()
    cp = classpath(args)
    with tempfile.TemporaryDirectory(prefix="study-isolated-") as temp:
        root = Path(temp)
        fixture, events, roundtrip = (root / n for n in ("fixture", "events", "roundtrip"))
        run(sys.executable, "-X", "utf8", "tools/study_sample.py", fixture, "--day", "2026-10-10")
        files = [SRC / (name + ".java") for name in ("PdfEntry", "SubjectCatalog", "VaultIndex", "VaultFiles", "ShelfHistory", "ShelfTracker", "CopyReview")]
        files.extend(SRC.glob("Study*.java"))
        files.extend(SRC.glob("SubjectData*.java"))
        files.extend(TEST.glob("Study*Test.java"))
        files.append(TEST / "SubjectCatalogTest.java")
        run("javac", "-Xlint:-options", "--release", "8", "-encoding", "UTF-8", "-d", root / "classes", "-cp", cp, *files)
        runner = ["-cp", str(root / "classes") + os.pathsep + cp, "org.junit.runner.JUnitCore"]
        run("java", "-Dfile.encoding=UTF-8", f"-Dstudy.sample={fixture}", f"-Dstudy.export={events}",
            f"-Dstudy.atlas={args.atlas_source or ''}",
            *runner, PACKAGE + ".SubjectCatalogTest", PACKAGE + ".StudyStoreTest")
        # Stub only the Obsidian UI host. The built module uses its normal desktop file adapter.
        stub = root / "host" / "obsidian"
        stub.mkdir(parents=True)
        (stub / "index.js").write_text("""
class Element {
  constructor(tag) { this.tag=tag; this.children=[]; this.style={}; }
  setText(text) { this.text=text; }
  createEl(tag,opts={}) {
    const el=new Element(tag); Object.assign(el,opts); this.children.push(el); return el;
  }
  createDiv() { return this.createEl('div'); }
  createSpan(opts) { return this.createEl('span',opts); }
  empty() { this.children=[]; }
}
class Modal {
  constructor() { this.contentEl=new Element('main'); this.titleEl=new Element('title'); }
  open() { this.onOpen(); }
  close() { this.onClose(); }
}
module.exports={Plugin:class{},Modal,PluginSettingTab:class{},Setting:class{},
  Notice:class{constructor(){global.studyNotices=(global.studyNotices||0)+1}}};
""", encoding="utf-8")
        env = dict(os.environ, STUDY_FIXTURE=str(fixture), STUDY_EVENTS=str(events), STUDY_ROUNDTRIP=str(roundtrip))
        env["NODE_PATH"] = os.pathsep.join(filter(None,[str(stub.parent), os.environ.get("NODE_PATH","")]))
        run("node", PLUGIN / "build.cjs", env=env)
        run("node", "--test", PLUGIN / "receiver.test.cjs", PLUGIN / "auto-receive.test.cjs", PLUGIN / "devices.test.cjs", env=env)
        run("java", "-Dfile.encoding=UTF-8", f"-Dstudy.roundtrip={roundtrip}", *runner, PACKAGE + ".StudyReceiptTest")
        print("六科隔离往返验证通过。")


if __name__ == "__main__":
    main()
