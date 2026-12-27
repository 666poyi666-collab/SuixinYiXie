# 随心一写 0.4.0 · 联测版

Android 平板原生 PDF 手写测试版，适用于最小宽度 600dp 的平板。使用系统文件选择器连接本地仓库。电脑继续用 Obsidian，外部文件同步由现有同步服务负责。

## 学科中心

从书库的「学科中心」或阅读页左上角的四格图标进入。按当前 PDF 的仓库相对路径、物理页匹配题卡，可按题号、篇目或资料名搜索。讲义已在本机时可跳转原页，未找到原文件时显示待同步。跨文档返回可恢复来源页及缩放位置。学科数据只读，打开题卡不会计作完成。

| 科目 | 数据入口 |
| --- | --- |
| 数学 | 数学索引、原题、笔记、错题。识别带题面标题的错题，可切换答案与解析 |
| 生物、化学 | 复用各自原题和学习索引，区分物理页与印刷页 |
| 语文 | 篇目和已安排新篇的日期。没有重新实现复习调度 |
| 英语 | 忆构词族、阅读预习词表、题册 |
| 物理 | 本地 PDF 和 Markdown 笔记。未连接课程平台 |

读取生物语文/插件源码/src/chem 内 math.local.json、biology.local.json 和 jumps.local.json，以及生物语文/学习数据、英语/背单词/data 下指定文件。安卓不执行仓库中的脚本。资料更新后可在仓库菜单重新扫描。数学公式使用本地 KaTeX 0.19.1，随包附 MIT 许可，公式视图阻止网络和文件访问。Markdown 仅支持有限格式。

## 操作

- 书库支持封面与列表、按路径搜索、文件夹筛选、星标和最近阅读。长按讲义可查看完整路径。左下角可以更换仓库或重新扫描。
- 阅读时点击左上侧栏图标切换 PDF 原页缩略图，点击页码跳转，右侧可以切换适宽、整页与专注阅读。点击当前笔或笔宽按钮可调整粗细。手指用于平移和缩放，手写笔用于书写。橡皮按整笔擦除。
- 勾号表示本机页面已载入或已保存。点按可查看状态或重试保存。此状态不代表电脑已经收到更新。

## 模块边界

| 模块 | 职责 |
| --- | --- |
| MainActivity | 系统目录权限、生命周期、窗口变化和页面切换 |
| VaultIndex、PdfEntry、LibraryModel | 目录索引、文档身份、搜索、星标、排序与阅读历史 |
| LibraryScreen、ReaderScreen、Ui | 书库与阅读界面、平板布局、控件和配色 |
| PdfBook、Previews | PDF 页面渲染、按需缩略图及有上限的内存缓存 |
| ReaderSession | 维护阅读文档、编辑历史、异步保存和翻页顺序 |
| PdfInkView | 手写指针、实时预览、笔刷、擦除及坐标变换 |
| PenProfile、InkContact、InkV3Adapter | 落笔冻结、触控过滤、v3 字段映射。既有圆珠笔保留原类型 |
| FountainV2、InkPainter | 页宽为 1000 的局部压感、位移增益、有限窗口平滑和同向轮廓填充。起收笔强度为自研配置 |
| SubjectCatalog、SubjectPanel、StudyNote、MathCard | 学科索引、跨科导航、只读题卡和离线数学公式 |
| InkPage、InkStore | v3 笔迹流式处理、三方合并、恢复草稿、备份与校验 |

## 构建与测试

使用 JDK 21 和 Android SDK 36，执行以下命令。

~~~powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest -PhandnoteAsciiBuild
~~~

输出位于 app/build/outputs/apk/debug/app-debug.apk。第二条命令使用临时英文目录规避 Windows 的 Gradle 测试进程路径问题。可选样本测试通过 HANDNOTE_TEST_DIR 指定隔离目录，输入为 sx.json、master.json、large.json 三份笔迹副本，结果写入该目录的 result-页码.json。

## 电脑端隔离验证

1. 在上述单元测试后运行 node desktop/verify.cjs。它从相邻的 obsidian_plugins/pdf-ink 和 handnote-linked 工程读取源码，在 build/ink-parity 下生成原版、适配版和测试插件副本，不向正式插件写入任何内容。
2. 可选的平板样本放入 HANDNOTE_TEST_DIR 目录，命名为 math-tablet.json、chem-tablet.json、sx-tablet.json，取对应题页最后一笔。隔离数据与构建产物不进 Git。
3. 设置 HANDNOTE_PDF_ROOT 指向有相应 PDF 的只读目录，按需设置 HANDNOTE_TEST_BROWSER，运行 python -X utf8 desktop/review_test.py。需要本机 PyMuPDF 和 Playwright。脚本用原 PDF 的只读渲染结果和隔离笔迹在离线浏览器调用 renderReviewPage，用本地替身提供 Obsidian 环境及进程传输。
4. 适配器目前只匹配 engine=2、input=2、penProfile=android、t=pen。生产启用前需复核其他仓库是否有同组合的旧笔，并确定长期版本标识。未安装电脑适配版时，新笔可能按电脑默认钢笔样式显示。

## 2026-12-27 验证边界

14 个测试通过，含 18 组事件和 9 个宽度样例。隔离测试构建对照 23 笔几何和 406 笔旧笔外观。数心 5、6 页、2000 题 258 页及化学第 1 页在本机模拟的当前页与非活动页两条批改路径中通过比对。虚拟平板验证了六科入口、写后跨科切换和原页恢复。华为安装包版本与文件摘要已核对，未在华为打开正式仓库。

当前钢笔按完整笔画构建预览，尚未做尾部增量计算和真笔延迟标定。系统目录写回不能保证跨设备原子互斥。双端同笔冲突会暂停，需继续完善恢复入口。正式 Syncthing 双向编辑、线上 MCP、学科进度写回和真机防误触仍未验收。
