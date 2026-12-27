# HandNote 0.3.0

Android 平板原生 PDF 手写测试版，适用于最小宽度 600dp 的平板。使用系统文件选择器连接本地仓库。电脑继续用 Obsidian，外部文件同步由现有同步服务负责。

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
| InkPage、InkStore | v3 笔迹流式处理、三方合并、恢复草稿、备份与校验 |

## 构建与测试

使用 JDK 21 和 Android SDK 36，执行以下命令。

~~~powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest -PhandnoteAsciiBuild
~~~

输出位于 app/build/outputs/apk/debug/app-debug.apk。第二条命令使用临时英文目录规避 Windows 的 Gradle 测试进程路径问题。可选样本测试通过 HANDNOTE_TEST_DIR 指定隔离目录，输入为 sx.json、master.json、large.json 三份笔迹副本，结果写入该目录的 result-页码.json。

## 验证边界

虚拟平板已测试横竖屏、星标搜索、书写、翻页、重开、整笔擦除与撤销重做。大文件按页解析，保存仍涉及整文件流式重写。系统目录接口无法保证与外部写入原子互斥，保留本机备份。双端同笔冲突会暂停写入。尚需完善冲突草稿处理、压感笔宽和分段擦除，验证真笔延迟、Syncthing 并发、电脑插件双向互改与 MCP 批改。使用隔离副本测试。
